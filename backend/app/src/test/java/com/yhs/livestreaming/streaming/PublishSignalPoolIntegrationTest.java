package com.yhs.livestreaming.streaming;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.yhs.livestreaming.streaming.app.StreamSessionRepository;
import com.yhs.livestreaming.streaming.domain.StreamSession;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import testsupport.AppIntegrationTest;

/**
 * ST-T064: 서로 다른 송출의 신호가 한꺼번에 와도 DB 연결이 고갈되지 않는다(ST-D059). 풀은 운영과 같은 기본 크기 10개다. 세션 조회를 마친 신호를
 * 풀 크기만큼 모아 두었다가 함께 풀어 주므로, 조회가 연결을 쥐고 있으면 모두가 두 번째 연결을 기다리는 순간이 우연이 아니라 순서로 만들어진다.
 *
 * <p>고갈과 환경 부하를 구분한다. 풀이 모두 쓰이는 채 {@link #STALL} 동안 끝난 요청이 없는데 PostgreSQL이 아무것도 실행하지 않으면 고갈이다.
 * 잠시 기다리는 것은 정상이다. 연결 획득 제한은 고갈을 빨리 드러내려고 운영 기본값(30초)보다 짧게 둔다.
 */
@SpringBootTest(properties = "spring.datasource.hikari.connection-timeout=5000")
@AutoConfigureMockMvc
@AppIntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class PublishSignalPoolIntegrationTest {

    private static final int POOL_SIZE = 10;
    private static final Duration WAIT = Duration.ofSeconds(60);
    private static final Duration STALL = Duration.ofSeconds(1);

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private DataSource dataSource;
    /** 대체하지 않는다. 조회를 마친 신호를 모으는 데만 쓴다. */
    @MockitoSpyBean
    private StreamSessionRepository sessions;
    @Value("${streaming.publish.auth-secret}")
    private String authSecret;

    private final ExecutorService workers = Executors.newCachedThreadPool();
    private final AtomicInteger finished = new AtomicInteger();
    private HikariDataSource hikari;

    private record Publish(long broadcastId, UUID sessionId, String pathId, String connection) {
    }

    @BeforeEach
    void setUp() throws Exception {
        hikari = dataSource.unwrap(HikariDataSource.class);
        assertThat(hikari.getMaximumPoolSize()).as("운영과 같은 기본 풀 크기").isEqualTo(POOL_SIZE);
    }

    @AfterEach
    void cleanUp() throws Exception {
        workers.shutdownNow();
        assertThat(workers.awaitTermination(WAIT.toSeconds(), TimeUnit.SECONDS)).as("동시 요청 종료").isTrue();
        reset(sessions);
        jdbc.update("DELETE FROM stream_sessions");
        jdbc.update("DELETE FROM broadcast_stream_sessions");
        jdbc.update("DELETE FROM broadcasts");
        jdbc.update("DELETE FROM members");
    }

    @ParameterizedTest
    @ValueSource(ints = {9, 10, 50})
    void simultaneousSignalsDoNotExhaustThePool(int count, CapturedOutput output) throws Exception {
        List<Publish> publishes = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            publishes.add(connecting(i));
        }

        burst("available", publishes, output);
        assertThat(count("broadcasts", "LIVE")).isEqualTo(count);
        assertThat(count("stream_sessions", "ACTIVE")).isEqualTo(count);

        burst("unavailable", publishes, output);
        assertThat(count("broadcasts", "INTERRUPTED")).isEqualTo(count);
        assertThat(count("stream_sessions", "CLOSED")).isEqualTo(count);
    }

    /** 신호를 한꺼번에 보내고, 그동안 다른 모듈의 조회도 함께 보낸다. */
    private void burst(String event, List<Publish> publishes, CapturedOutput output) throws Exception {
        CountDownLatch queried = new CountDownLatch(Math.min(publishes.size(), POOL_SIZE));
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean gateTimedOut = new AtomicBoolean();
        doAnswer(call -> {
            Object found = call.callRealMethod();
            queried.countDown();
            if (!release.await(WAIT.toSeconds(), TimeUnit.SECONDS)) {
                gateTimedOut.set(true);
            }
            return found;
        }).when(sessions).findByConnectionId(anyString());
        finished.set(0);
        int logged = output.getAll().length();

        List<Integer> signalCodes = new ArrayList<>();
        List<Integer> otherCodes = new ArrayList<>();
        try (PoolWatch watch = new PoolWatch()) {
            List<Future<Integer>> signals = publishes.stream().map(publish -> submit(() -> send(event, publish))).toList();
            assertThat(queried.await(WAIT.toSeconds(), TimeUnit.SECONDS)).as("신호가 세션을 조회함(아니면 환경 부하)").isTrue();
            List<Future<Integer>> others = new ArrayList<>(otherModules(publishes.get(0).broadcastId()));
            release.countDown();
            others.addAll(otherModules(publishes.get(0).broadcastId()));
            for (Future<Integer> signal : signals) {
                signalCodes.add(signal.get(WAIT.toSeconds(), TimeUnit.SECONDS));
            }
            for (Future<Integer> other : others) {
                otherCodes.add(other.get(WAIT.toSeconds(), TimeUnit.SECONDS));
            }
            watch.close();
            System.out.printf("[ST-T064] event=%s signals=%d maxActive=%d maxPending=%d starvedMs=%d endActive=%d endPending=%d%n",
                    event, publishes.size(), watch.maxActive, watch.maxPending, watch.starvedMillis,
                    pool().getActiveConnections(), pool().getThreadsAwaitingConnection());
            assertThat(watch.failure).as("풀 관찰 실패").isNull();
            assertThat(gateTimedOut).as("순서 제어 실패(환경 부하)").isFalse();
            assertThat(watch.starvedMillis).as("연결은 모두 쥐었는데 DB는 놀고 끝난 요청도 없던 시간(고갈)").isLessThan(STALL.toMillis());
        } finally {
            release.countDown();
        }
        assertThat(output.getAll().substring(logged)).as("고갈 증거 없이 난 연결 획득 시간 초과(환경 부하로 보고 다시 실행)")
                .doesNotContain("SQLTransientConnectionException");
        assertThat(signalCodes).as("신호 응답").containsOnly(204);
        assertThat(otherCodes).as("다른 모듈의 응답").containsOnly(200);
        assertThat(pool().getActiveConnections()).as("끝난 뒤 쓰는 연결").isZero();
        assertThat(pool().getThreadsAwaitingConnection()).as("끝난 뒤 기다리는 요청").isZero();
    }

    private List<Future<Integer>> otherModules(long broadcastId) {
        String broadcast = "/api/v1/broadcasts/" + broadcastId;
        return List.of(submit(() -> read(broadcast)), submit(() -> read(broadcast + "/comments")));
    }

    private Future<Integer> submit(java.util.concurrent.Callable<Integer> request) {
        return workers.submit(() -> {
            try {
                return request.call();
            } finally {
                finished.incrementAndGet();
            }
        });
    }

    private int read(String path) throws Exception {
        return mockMvc.perform(get(path)).andReturn().getResponse().getStatus();
    }

    private int send(String event, Publish publish) throws Exception {
        return mockMvc.perform(post("/internal/streaming/mediamtx/signals")
                .headers(headers -> headers.setBasicAuth("mediamtx", authSecret, StandardCharsets.UTF_8))
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .content("event=" + event + "&sourceType=webRTCSession&sourceId=" + publish.connection() + "&path=live/"
                        + publish.pathId())).andReturn().getResponse().getStatus();
    }

    private Publish connecting(int index) {
        long owner = jdbc.queryForObject("INSERT INTO members (username, password_hash, email, email_verified, nickname, "
                + "role, account_type, account_status, created_at, updated_at) VALUES (?, 'x', ?, true, ?, 'USER', 'LOCAL', "
                + "'ACTIVE', now(), now()) RETURNING id", Long.class, "owner" + index, "owner" + index + "@example.com",
                "방송자" + index);
        String pathId = UUID.randomUUID().toString().replace("-", "");
        long broadcastId = jdbc.queryForObject("INSERT INTO broadcasts (owner_id, title, stream_path_id, status, version, "
                + "created_at, updated_at) VALUES (?, '제목', ?, 'READY', 0, now(), now()) RETURNING id", Long.class, owner,
                pathId);
        UUID sessionId = UUID.randomUUID();
        String connection = UUID.randomUUID().toString();
        StreamSession session = StreamSession.prepare(sessionId, broadcastId, owner, String.format("%064x", index + 1),
                Instant.now().plusSeconds(300));
        session.markConnecting(connection);
        sessions.saveAndFlush(session);
        return new Publish(broadcastId, sessionId, pathId, connection);
    }

    private int count(String table, String status) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE status = ?", Integer.class, status);
    }

    private HikariPoolMXBean pool() {
        return hikari.getHikariPoolMXBean();
    }

    /** 풀 사용량을 계속 읽고, 진행이 멈춘 시간을 잰다. PostgreSQL 상태는 풀 밖의 연결로 읽는다. */
    private final class PoolWatch implements AutoCloseable {

        private final Connection observer;
        private final Thread thread;
        private volatile boolean stopped;
        private volatile int maxActive;
        private volatile int maxPending;
        private volatile long starvedMillis;
        private volatile Throwable failure;

        PoolWatch() throws SQLException {
            observer = DriverManager.getConnection(hikari.getJdbcUrl(), hikari.getUsername(), hikari.getPassword());
            thread = new Thread(this::watch, "pool-watch");
            thread.setUncaughtExceptionHandler((stoppedThread, ex) -> failure = ex);
            thread.start();
        }

        private void watch() {
            long since = 0;
            int finishedThen = -1;
            while (!stopped) {
                int active = pool().getActiveConnections();
                int pending = pool().getThreadsAwaitingConnection();
                maxActive = Math.max(maxActive, active);
                maxPending = Math.max(maxPending, pending);
                int finishedNow = finished.get();
                if (active < POOL_SIZE || pending == 0 || finishedNow != finishedThen || databaseIsWorking()) {
                    since = System.nanoTime();
                    finishedThen = finishedNow;
                } else {
                    starvedMillis = Math.max(starvedMillis, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - since));
                }
                try {
                    Thread.sleep(5);
                } catch (InterruptedException ex) {
                    return;
                }
            }
        }

        private boolean databaseIsWorking() {
            try (Statement statement = observer.createStatement(); ResultSet working = statement.executeQuery(
                    "SELECT count(*) FROM pg_stat_activity WHERE datname = current_database() "
                            + "AND backend_type = 'client backend' AND pid <> pg_backend_pid() AND state = 'active'")) {
                working.next();
                return working.getInt(1) > 0;
            } catch (SQLException ex) {
                throw new IllegalStateException(ex);
            }
        }

        @Override
        public void close() throws SQLException, InterruptedException {
            stopped = true;
            thread.join();
            observer.close();
        }
    }
}
