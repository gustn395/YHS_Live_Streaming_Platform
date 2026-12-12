package com.yhs.livestreaming.streaming.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import com.yhs.livestreaming.broadcast.app.api.BroadcastTransitionApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastTransitionResult;
import com.yhs.livestreaming.broadcast.app.api.PublishAllowance;
import com.yhs.livestreaming.global.persistence.GlobalJpaConfig;
import com.yhs.livestreaming.streaming.domain.StreamSession;
import com.yhs.livestreaming.streaming.out.StreamSessionRepositoryAdapter;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * ST-T046: 종료와 Publish 인증·송출 신호의 경쟁을 실제 PostgreSQL로 확인한다. 종료와 인증의 순서는 세션 행을 잠가 두 UPDATE를 줄
 * 세우는 방식으로 정한다(먼저 기다린 쪽이 먼저 반영된다). MediaMTX 연결 종료는 대역이다.
 */
@DataJpaTest(properties = {"spring.jpa.hibernate.ddl-auto=validate",
        "streaming.publish.auth-secret=auth-secret-0123456789abcdefghijk",
        "streaming.publish.api-secret=api-secret-0123456789abcdefghijklm"})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({StreamStopService.class, PublishAuthorizationService.class, PublishSignalService.class,
        StreamSessionRepositoryAdapter.class, GlobalJpaConfig.class, StreamStopConcurrencyIntegrationTest.Fixtures.class})
@Testcontainers
class StreamStopConcurrencyIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private static final Instant NOW = Instant.parse("2026-12-11T12:00:00Z");
    private static final long BROADCAST = 10L;
    private static final long OWNER = 20L;
    private static final String PATH_ID = "0123456789abcdef0123456789abcdef";
    private static final UUID SESSION = UUID.fromString("00000000-0000-4000-8000-000000000001");

    /** broadcast 대역. 종료 명령이 커밋되면 ENDED로 보인다. */
    static class FakeBroadcast implements BroadcastQueryApi, BroadcastTransitionApi {
        volatile boolean ended;

        @Override
        public Optional<BroadcastStatusView> findStatus(long broadcastId) {
            return Optional.of(new BroadcastStatusView(BROADCAST, OWNER,
                    ended ? BroadcastState.ENDED : BroadcastState.INTERRUPTED, ended ? null : NOW.plusSeconds(180),
                    PATH_ID));
        }

        @Override
        public Optional<BroadcastStatusView> findStatusByStreamPathId(String streamPathId) {
            return Optional.empty();
        }

        @Override
        public java.util.List<com.yhs.livestreaming.broadcast.app.api.LiveBroadcast> findLiveBroadcasts(long after, int limit) {
            throw new UnsupportedOperationException();
        }

        @Override
        public PublishAllowance checkPublishAllowance(long broadcastId, long memberId) {
            return ended ? PublishAllowance.ENDED : PublishAllowance.ALLOWED;
        }

        @Override
        public BroadcastTransitionResult end(long broadcastId, long memberId) {
            boolean already = ended;
            ended = true;
            return already ? BroadcastTransitionResult.ALREADY_APPLIED : BroadcastTransitionResult.CHANGED;
        }

        @Override
        public BroadcastTransitionResult confirmPublish(long broadcastId, long memberId, UUID streamSessionId) {
            return ended ? BroadcastTransitionResult.REJECTED : BroadcastTransitionResult.CHANGED;
        }

        @Override
        public BroadcastTransitionResult interrupt(long broadcastId, UUID streamSessionId) {
            return BroadcastTransitionResult.STALE_IGNORED;
        }
    }

    static class FakeMedia implements MediaSessionKicker {
        final List<UUID> kicked = new CopyOnWriteArrayList<>();
        volatile Runnable duringKick = () -> { };

        @Override
        public MediaKickResult kick(UUID connectionId) {
            kicked.add(connectionId);
            duringKick.run();
            return MediaKickResult.STOPPED;
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Fixtures {
        @Bean
        Clock clock() {
            return Clock.fixed(NOW, ZoneOffset.UTC);
        }

        @Bean
        FakeBroadcast broadcast() {
            return new FakeBroadcast();
        }

        @Bean
        FakeMedia media() {
            return new FakeMedia();
        }
    }

    @Autowired
    private StreamStopService stops;
    @Autowired
    private PublishAuthorizationService authorizations;
    @Autowired
    private PublishSignalService signals;
    @Autowired
    private StreamSessionRepository repository;
    @Autowired
    private FakeBroadcast broadcast;
    @Autowired
    private FakeMedia media;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlatformTransactionManager transactionManager;

    private PublishCredentials.Issued credential;
    private ExecutorService executor;

    @BeforeEach
    void setUp() {
        executor = Executors.newFixedThreadPool(3); // 행 잠금·인증·종료가 동시에 기다린다
        broadcast.ended = false;
        media.kicked.clear();
        media.duringKick = () -> { };
        credential = PublishCredentials.issue();
    }

    @AfterEach
    void cleanUp() throws InterruptedException {
        try {
            stopExecutor();
        } finally {
            jdbc.execute("ALTER TABLE stream_sessions DROP CONSTRAINT IF EXISTS test_no_closed");
            jdbc.update("DELETE FROM stream_sessions");
        }
    }

    /** 테스트가 실패해도 남은 작업이 행 잠금을 잡은 채 다음 테스트로 넘어가지 않게, 끝나기를 기다리고 안 끝나면 중단시킨다. */
    private void stopExecutor() throws InterruptedException {
        executor.shutdown();
        if (!executor.awaitTermination(10, TimeUnit.SECONDS)) {
            executor.shutdownNow();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).as("비동기 작업 종료").isTrue();
        }
    }

    @Test
    void connectingCommittedWhileStoppingIsStillKicked() throws Exception {
        repository.save(preparing());
        String connection = UUID.randomUUID().toString();
        CompletableFuture<MediaMtxAuthResult> offer;
        CompletableFuture<StoppedStream> stop;
        try (RowLock lock = lockSession()) {
            offer = CompletableFuture.supplyAsync(() -> offer(connection), executor);
            awaitLockWaiters(1);
            stop = CompletableFuture.supplyAsync(this::stop, executor);
            awaitLockWaiters(2);
        }

        assertThat(offer.get(10, TimeUnit.SECONDS)).isEqualTo(MediaMtxAuthResult.ALLOWED);
        assertThat(stop.get(10, TimeUnit.SECONDS).mediaStopped()).isTrue();
        assertThat(media.kicked).containsExactly(UUID.fromString(connection));
        assertThat(status()).isEqualTo("CLOSED");
    }

    @Test
    void publishIsDeniedWhenStopCommitsFirst() throws Exception {
        repository.save(preparing());
        CompletableFuture<StoppedStream> stop;
        CompletableFuture<MediaMtxAuthResult> offer;
        try (RowLock lock = lockSession()) {
            stop = CompletableFuture.supplyAsync(this::stop, executor);
            awaitLockWaiters(1);
            broadcast.ended = false; // 인증이 ENDED 커밋 전에 송출 허용을 확인한 상황
            offer = CompletableFuture.supplyAsync(() -> offer(UUID.randomUUID().toString()), executor);
            awaitLockWaiters(2);
            broadcast.ended = true;
        }

        assertThat(stop.get(10, TimeUnit.SECONDS).mediaStopped()).isTrue();
        assertThat(offer.get(10, TimeUnit.SECONDS)).isEqualTo(MediaMtxAuthResult.DENIED_CONFLICT);
        assertThat(media.kicked).isEmpty();
        assertThat(status()).isEqualTo("CLOSED");
    }

    @Test
    void preparingCreatedAfterStopCannotPublish() {
        assertThat(stop().mediaStopped()).isTrue();

        repository.save(preparing());

        assertThat(offer(UUID.randomUUID().toString())).isEqualTo(MediaMtxAuthResult.DENIED_BROADCAST);
        assertThat(status()).isEqualTo("PREPARING");
    }

    @Test
    void disconnectSignalDuringKickIsNotOverwritten() {
        String connection = saveConnected(true);
        Instant endedBySignal = NOW.plusSeconds(5);
        media.duringKick = () -> {
            assertThat(signal("unavailable", connection)).isEqualTo(PublishSignalResult.HANDLED);
            jdbc.update("UPDATE stream_sessions SET ended_at = ?", Timestamp.from(endedBySignal));
        };

        assertThat(stop().mediaStopped()).isTrue();

        assertThat(status()).isEqualTo("CLOSED");
        assertThat(repository.findById(SESSION).orElseThrow().getEndedAt()).isEqualTo(endedBySignal);
    }

    @Test
    void sessionRejectedByStartSignalDuringKickStaysFailed() {
        String connection = saveConnected(false);
        media.duringKick = () -> {
            media.duringKick = () -> { }; // 거부된 신호도 같은 연결을 끊는다(ST-D042)
            assertThat(signal("available", connection)).isEqualTo(PublishSignalResult.HANDLED);
        };

        assertThat(stop().mediaStopped()).isTrue();

        assertThat(status()).isEqualTo("FAILED");
    }

    /** 연결은 끊겼는데 CLOSED 저장이 실패한 뒤의 복구. kick 중에 테이블을 바꾸므로 종료가 잠금을 잡고 있지 않은 것도 확인한다. */
    @Test
    void requestAgainClosesSessionWhoseClosingFailed() {
        UUID connection = UUID.fromString(saveConnected(true));
        media.duringKick = () -> jdbc.execute(
                "ALTER TABLE stream_sessions ADD CONSTRAINT test_no_closed CHECK (status <> 'CLOSED')");

        assertThat(stop().mediaStopped()).isFalse();
        assertThat(status()).isEqualTo("STOPPING");

        media.duringKick = () -> { };
        jdbc.execute("ALTER TABLE stream_sessions DROP CONSTRAINT test_no_closed");

        assertThat(stop().mediaStopped()).isTrue();
        assertThat(media.kicked).containsExactly(connection, connection);
        assertThat(status()).isEqualTo("CLOSED");
    }

    @Test
    void everyConnectedSessionOfTheBroadcastIsKickedNewestFirst() {
        UUID oldest = insertEnded(BROADCAST, "FAILED", 30);
        UUID newest = insertEnded(BROADCAST, "CLOSED", 10);
        insertEnded(BROADCAST + 1, "CLOSED", 5);

        assertThat(stop().mediaStopped()).isTrue();

        assertThat(media.kicked).containsExactly(newest, oldest);
    }

    @Test
    void mustBeCalledOutsideATransaction() {
        assertThatThrownBy(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> stop()))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThat(broadcast.ended).isFalse();
    }

    private StoppedStream stop() {
        return stops.stop(BROADCAST, OWNER);
    }

    private MediaMtxAuthResult offer(String connectionId) {
        return authorizations.authorize(new MediaMtxAuthRequest("192.168.0.20", "", "", credential.value(), "publish",
                "live/" + PATH_ID, connectionId));
    }

    private PublishSignalResult signal(String event, String connection) {
        return signals.handle(new PublishSignal(event, "webRTCSession", connection, "live/" + PATH_ID));
    }

    private StreamSession preparing() {
        return StreamSession.prepare(SESSION, BROADCAST, OWNER, credential.hash(), NOW.plusSeconds(300));
    }

    /** 연결 식별자가 있는 세션(CONNECTING, active면 ACTIVE)을 저장하고 그 식별자를 돌려준다. */
    private String saveConnected(boolean active) {
        String connection = UUID.randomUUID().toString();
        StreamSession session = preparing();
        session.markConnecting(connection);
        if (active) {
            session.markActive(NOW.minusSeconds(60));
        }
        repository.save(session);
        return connection;
    }

    /** 끝난 세션을 넣고 연결 식별자를 돌려준다. */
    private UUID insertEnded(long broadcastId, String state, int minutesAgo) {
        UUID connection = UUID.randomUUID();
        jdbc.update("INSERT INTO stream_sessions (id, broadcast_id, publisher_id, status, connection_id, credential_hash, "
                + "credential_expires_at, ended_at, version, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, now(), "
                + "now(), 1, now() - make_interval(mins => ?), now())", UUID.randomUUID(), broadcastId, OWNER, state,
                connection.toString(), PublishCredentials.issue().hash(), minutesAgo);
        return connection;
    }

    private String status() {
        return jdbc.queryForObject("SELECT status FROM stream_sessions WHERE id = ?", String.class, SESSION);
    }

    private interface RowLock extends AutoCloseable {
    }

    /** 세션 행을 잠근다. 닫으면 풀린다. */
    private RowLock lockSession() {
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<Void> holder = CompletableFuture.runAsync(() -> new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> {
                    jdbc.queryForObject("SELECT version FROM stream_sessions WHERE id = ? FOR UPDATE", Long.class, SESSION);
                    locked.countDown();
                    await(release);
                }), executor);
        await(locked);
        return () -> {
            release.countDown();
            holder.get(10, TimeUnit.SECONDS);
        };
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(30, TimeUnit.SECONDS)) {
                throw new IllegalStateException("latch timeout");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private void awaitLockWaiters(int expected) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            Integer waiting = jdbc.queryForObject("""
                    SELECT count(*) FROM pg_stat_activity
                    WHERE datname = current_database() AND wait_event_type = 'Lock'
                    """, Integer.class);
            if (waiting != null && waiting >= expected) {
                return;
            }
            Thread.sleep(20);
        }
        throw new IllegalStateException("no session waited for a lock");
    }
}
