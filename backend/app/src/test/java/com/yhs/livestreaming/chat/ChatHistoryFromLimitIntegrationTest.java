package com.yhs.livestreaming.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.jayway.jsonpath.JsonPath;
import com.yhs.livestreaming.chat.app.ChatMessageRepository;
import com.zaxxer.hikari.HikariDataSource;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import testsupport.AppIntegrationTest;

/**
 * 시각 기준 조회의 동시 실행 제한(CH-D083, CH-T062)을 실제 보안 필터·커넥션 풀·PostgreSQL로 본다. 시작 위치를 찾은 요청을 트랜잭션을 연 채로 래치에서
 * 멈춰 허용량을 소진한다. 시간을 재거나 정해진 시간만큼 쉬지 않는다. 대기 시간은 실패를 알리는 상한일 뿐이다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@AppIntegrationTest
@Import(ChatHistoryFromLimitIntegrationTest.Doubles.class)
class ChatHistoryFromLimitIntegrationTest {

    private static final int LIMIT = 4;
    private static final int REQUESTS = 12;
    private static final String FROM = "?from=2026-01-01T00:00:00Z";
    /** 풀의 커넥션 대기(30초)보다 짧아, 커넥션을 기다리면 실패한다. */
    private static final Duration WAIT = Duration.ofSeconds(10);

    /** {@code latch}가 있으면 시작 위치를 찾은 요청이 자기 DB 연결의 PID를 알리고 멈춘다. */
    static class Hold {
        final BlockingQueue<Integer> holders = new LinkedBlockingQueue<>();
        volatile CountDownLatch latch;
    }

    @TestConfiguration
    static class Doubles {
        @Bean
        Hold hold() {
            return new Hold();
        }

        @Bean
        @Primary
        ChatMessageRepository holdingRepository(@Qualifier("chatMessageRepositoryAdapter") ChatMessageRepository real,
                                                Hold hold, JdbcTemplate jdbc) {
            return (ChatMessageRepository) Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[] {ChatMessageRepository.class}, (proxy, method, args) -> {
                        Object result;
                        try {
                            result = method.invoke(real, args);
                        } catch (InvocationTargetException e) {
                            throw e.getCause();
                        }
                        CountDownLatch latch = hold.latch;
                        if (latch != null && method.getName().equals("findFirstVisibleIdFrom")) {
                            hold.holders.add(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
                            latch.await();
                        }
                        return result;
                    });
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private Hold hold;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    private final ExecutorService pool = Executors.newFixedThreadPool(REQUESTS + 1);
    private final ExecutorCompletionService<MockHttpServletResponse> requests = new ExecutorCompletionService<>(pool);
    private long broadcast;
    private long message;

    @BeforeEach
    void setUp() {
        long owner = jdbc.queryForObject("INSERT INTO members (username, password_hash, email, email_verified, nickname, role, "
                + "account_type, account_status, created_at, updated_at) VALUES ('fromlimit', 'x', 'fromlimit@example.com', "
                + "true, '제한시험', 'USER', 'LOCAL', 'ACTIVE', now(), now()) RETURNING id", Long.class);
        broadcast = insertBroadcast(owner, "1");
        message = jdbc.queryForObject("INSERT INTO chat_messages (broadcast_id, sender_id, client_message_id, message_type, "
                + "content, created_at) VALUES (?, ?, gen_random_uuid(), 'TEXT', '메시지', now()) RETURNING id", Long.class,
                broadcast, owner);
        hold.holders.clear();
        hold.latch = new CountDownLatch(1);
    }

    private long insertBroadcast(long owner, String path) {
        return jdbc.queryForObject("INSERT INTO broadcasts (owner_id, title, description, stream_path_id, status, "
                + "active_stream_session_id, started_at, ended_at, version, created_at, updated_at) VALUES (?, '방송', '설명', "
                + "?, 'ENDED', gen_random_uuid(), now() - interval '1 hour', now(), 0, now(), now()) RETURNING id", Long.class,
                owner, path.repeat(32));
    }

    @AfterEach
    void cleanUp() throws Exception {
        release();
        pool.shutdown();
        assertThat(pool.awaitTermination(40, TimeUnit.SECONDS)).isTrue();
        jdbc.update("DELETE FROM chat_messages");
        jdbc.update("DELETE FROM broadcasts");
        jdbc.update("DELETE FROM members");
    }

    private void release() {
        CountDownLatch latch = hold.latch;
        hold.latch = null;
        if (latch != null) {
            latch.countDown();
        }
    }

    private MockHttpServletResponse chats(long broadcastId, String query) throws Exception {
        return mockMvc.perform(get("/api/v1/broadcasts/" + broadcastId + "/chats" + query)).andReturn().getResponse();
    }

    /** 커넥션이나 허가를 기다리면 {@link #WAIT} 뒤에 실패한다. */
    private <T> T soon(Callable<T> work) throws Exception {
        return pool.submit(work).get(WAIT.toSeconds(), TimeUnit.SECONDS);
    }

    private MockHttpServletResponse nextResponse() throws Exception {
        Future<MockHttpServletResponse> done = requests.poll(WAIT.toSeconds(), TimeUnit.SECONDS);
        assertThat(done).as("끝난 from 요청").isNotNull();
        return done.get();
    }

    private static void assertProblem(MockHttpServletResponse response, int status, String code) throws Exception {
        assertThat(response.getStatus()).isEqualTo(status);
        assertThat(response.getContentType()).startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        assertThat(JsonPath.<String>read(response.getContentAsString(), "$.code")).isEqualTo(code);
    }

    /** {@value #LIMIT}건이 서로 다른 커넥션에서 트랜잭션을 연 채 멈춰 있는지 PostgreSQL에서 확인한다. */
    private void assertHoldingConnections() throws Exception {
        List<Integer> pids = new ArrayList<>();
        for (int i = 0; i < LIMIT; i++) {
            Integer pid = hold.holders.poll(WAIT.toSeconds(), TimeUnit.SECONDS);
            assertThat(pid).as("허가를 얻은 요청 %d", i + 1).isNotNull();
            pids.add(pid);
        }
        assertThat(pids).doesNotHaveDuplicates();
        for (int pid : pids) {
            assertThat(soon(() -> jdbc.queryForObject("SELECT state FROM pg_stat_activity WHERE pid = ?", String.class,
                    pid))).isEqualTo("idle in transaction");
        }
    }

    /** 요청 {@value #REQUESTS}건을 겹쳐 {@value #LIMIT}건만 멈추고 나머지는 기다리지 않고 거부되는지 본다. */
    private void exhaustPermits() throws Exception {
        for (int i = 0; i < REQUESTS; i++) {
            requests.submit(() -> chats(broadcast, FROM));
        }
        for (int i = 0; i < REQUESTS - LIMIT; i++) {
            assertProblem(nextResponse(), 503, "CHAT_HISTORY_BUSY");
        }
        assertHoldingConnections();
        assertThat(hold.holders).as("한도를 넘어 조회한 요청").isEmpty();
    }

    private void assertHeldRequestsSucceedAfterRelease() throws Exception {
        release();
        for (int i = 0; i < LIMIT; i++) {
            MockHttpServletResponse response = nextResponse();
            assertThat(response.getStatus()).isEqualTo(200);
            assertThat(JsonPath.<List<Integer>>read(response.getContentAsString(), "$.items[*].messageId"))
                    .containsExactly((int) message);
        }
    }

    @Test
    void excessFromRequestsAreRejectedAndPermitsAreReturned() throws Exception {
        assertThat(dataSource.unwrap(HikariDataSource.class).getMaximumPoolSize()).isEqualTo(10).isLessThan(REQUESTS);
        exhaustPermits();
        assertHeldRequestsSucceedAfterRelease();

        // 다시 채웠을 때도 정확히 같은 수만 들어간다. 허가가 새거나 거부가 허가를 늘렸으면 수가 달라진다
        hold.latch = new CountDownLatch(1);
        exhaustPermits();
        assertHeldRequestsSucceedAfterRelease();
    }

    @Test
    void otherReadsAndInvalidInputsKeepTheirResponsesWhilePermitsAreExhausted() throws Exception {
        exhaustPermits();

        for (String query : List.of("", "?before=" + (message + 1), "?after=0")) {
            MockHttpServletResponse response = soon(() -> chats(broadcast, query));
            assertThat(response.getStatus()).as(query).isEqualTo(200);
            assertThat(JsonPath.<List<Integer>>read(response.getContentAsString(), "$.items[*].messageId")).as(query)
                    .containsExactly((int) message);
        }
        for (String query : List.of("?from=abc", "?from=", FROM + "&size=0", FROM + "&size=101", FROM + "&size=abc",
                FROM + "&before=5", FROM + "&after=0")) {
            assertProblem(soon(() -> chats(broadcast, query)), 400, "COMMON_INVALID_INPUT");
        }
    }

    /** 허용량은 모든 방송이 함께 쓰고, 방송 확인(DB 조회)보다 먼저 거부한다. */
    @Test
    void theLimitIsSharedByAllBroadcastsAndComesBeforeTheBroadcastLookup() throws Exception {
        long other = insertBroadcast(jdbc.queryForObject("SELECT id FROM members", Long.class), "2");
        exhaustPermits();

        assertProblem(soon(() -> chats(other, FROM)), 503, "CHAT_HISTORY_BUSY");
        assertProblem(soon(() -> chats(987654321L, FROM)), 503, "CHAT_HISTORY_BUSY");
    }

    /**
     * 거부와 입력 오류는 커넥션이 하나도 남지 않아도 바로 응답한다. 서비스 메서드에 {@code @Transactional}이 붙어 프록시가 허가보다 먼저 트랜잭션을 시작하면
     * 커넥션을 기다리다 실패한다.
     */
    @Test
    void rejectedAndInvalidRequestsNeedNoConnection() throws Exception {
        exhaustPermits();
        List<Connection> rest = new ArrayList<>();
        try {
            for (int i = LIMIT; i < dataSource.unwrap(HikariDataSource.class).getMaximumPoolSize(); i++) {
                rest.add(dataSource.getConnection());
            }

            assertProblem(soon(() -> chats(broadcast, FROM)), 503, "CHAT_HISTORY_BUSY");
            assertProblem(soon(() -> chats(broadcast, FROM + "&size=0")), 400, "COMMON_INVALID_INPUT");
        } finally {
            for (Connection connection : rest) {
                connection.close();
            }
        }
    }
}
