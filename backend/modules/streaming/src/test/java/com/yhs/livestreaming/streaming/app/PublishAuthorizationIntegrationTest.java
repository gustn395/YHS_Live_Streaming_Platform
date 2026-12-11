package com.yhs.livestreaming.streaming.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import com.yhs.livestreaming.broadcast.app.api.PublishAllowance;
import com.yhs.livestreaming.global.persistence.GlobalJpaConfig;
import com.yhs.livestreaming.streaming.domain.StreamSession;
import com.yhs.livestreaming.streaming.domain.StreamSessionStatus;
import com.yhs.livestreaming.streaming.out.StreamSessionRepositoryAdapter;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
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
 * ST-T037: 같은 자격증명의 동시 Publish 인증은 실제 PostgreSQL에서 하나만 CONNECTING 전이에 성공하고 나머지는 거부된다(ST-D020 (3),
 * 기존 {@code @Version}). 허용은 커밋 뒤에만 나가므로 거부된 쪽은 세션을 바꾸지 않는다. 순서를 고른 경쟁은 한쪽 트랜잭션을 커밋 전에
 * 붙잡아 두는 방식이다(StreamSessionServiceIntegrationTest와 같다).
 */
@DataJpaTest(properties = {"spring.jpa.hibernate.ddl-auto=validate",
        "streaming.publish.auth-secret=auth-secret-0123456789abcdefghijk",
        "streaming.publish.api-secret=api-secret-0123456789abcdefghijklm"})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({PublishAuthorizationService.class, StreamSessionRepositoryAdapter.class, GlobalJpaConfig.class,
        PublishAuthorizationIntegrationTest.Fixtures.class})
@Testcontainers
class PublishAuthorizationIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private static final Instant NOW = Instant.parse("2026-12-10T12:00:00Z");
    private static final long BROADCAST = 10L;
    private static final long OWNER = 20L;
    private static final String PATH_ID = "0123456789abcdef0123456789abcdef";
    private static final UUID SESSION = UUID.fromString("00000000-0000-4000-8000-000000000001");

    @TestConfiguration(proxyBeanMethods = false)
    static class Fixtures {
        @Bean
        Clock clock() {
            return Clock.fixed(NOW, ZoneOffset.UTC);
        }

        @Bean
        BroadcastQueryApi broadcastQueryApi() {
            BroadcastStatusView ready = new BroadcastStatusView(BROADCAST, OWNER, BroadcastState.READY, null, PATH_ID);
            return new BroadcastQueryApi() {
                @Override
                public Optional<BroadcastStatusView> findStatus(long broadcastId) {
                    return broadcastId == BROADCAST ? Optional.of(ready) : Optional.empty();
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
                    return PublishAllowance.ALLOWED;
                }
            };
        }
    }

    @Autowired
    private PublishAuthorizationService service;

    @Autowired
    private StreamSessionRepository repository;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private PublishCredentials.Issued credential;

    @BeforeEach
    void saveSession() {
        credential = PublishCredentials.issue();
        repository.save(StreamSession.prepare(SESSION, BROADCAST, OWNER, credential.hash(), NOW.plusSeconds(300)));
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM stream_sessions");
    }

    private MediaMtxAuthResult offer(String connectionId) {
        return service.authorize(new MediaMtxAuthRequest("192.168.0.20", "", "", credential.value(), "publish",
                "live/" + PATH_ID, connectionId));
    }

    @Test
    void consumptionIsCommittedBeforeAllow() {
        String connection = UUID.randomUUID().toString();

        assertThat(offer(connection)).isEqualTo(MediaMtxAuthResult.ALLOWED);

        // 다른 연결(새 조회)에서 이미 커밋된 결과가 보인다
        assertThat(jdbc.queryForObject("SELECT status FROM stream_sessions WHERE id = ?", String.class, SESSION))
                .isEqualTo("CONNECTING");
        assertThat(jdbc.queryForObject("SELECT connection_id FROM stream_sessions WHERE id = ?", String.class, SESSION))
                .isEqualTo(connection);
    }

    @Test
    void transitionCommittedFirstMakesSameCredentialOfferLose() throws Exception {
        String first = UUID.randomUUID().toString();
        CountDownLatch changed = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<Void> holder = CompletableFuture.runAsync(() -> new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> {
                    StreamSession session = repository.findById(SESSION).orElseThrow();
                    session.markConnecting(first);
                    repository.saveAndFlush(session);
                    changed.countDown();
                    await(release);
                }));
        await(changed);

        // 커밋 전이라 1차 검증(PREPARING)은 통과하고, 소비 UPDATE가 행 잠금을 기다린 뒤 낙관적 잠금으로 진다
        CompletableFuture<MediaMtxAuthResult> contender = CompletableFuture.supplyAsync(
                () -> offer(UUID.randomUUID().toString()));
        awaitLockWaiters(1);
        release.countDown();
        holder.get(10, TimeUnit.SECONDS);

        assertThat(contender.get(10, TimeUnit.SECONDS)).isEqualTo(MediaMtxAuthResult.DENIED_CONFLICT);
        StreamSession after = repository.findById(SESSION).orElseThrow();
        assertThat(after.getStatus()).isEqualTo(StreamSessionStatus.CONNECTING);
        assertThat(after.getConnectionId()).isEqualTo(first);
        assertThat(offer(UUID.randomUUID().toString())).isEqualTo(MediaMtxAuthResult.DENIED_CREDENTIAL);
    }

    @Test
    void parallelOffersWithSameCredentialAllowExactlyOne() throws Exception {
        int contenders = 8;
        ExecutorService pool = Executors.newFixedThreadPool(contenders);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<String> connections = new ArrayList<>();
            List<Future<MediaMtxAuthResult>> results = new ArrayList<>();
            for (int i = 0; i < contenders; i++) {
                String connection = UUID.randomUUID().toString();
                connections.add(connection);
                results.add(pool.submit(() -> {
                    await(start);
                    return offer(connection);
                }));
            }
            start.countDown();

            List<MediaMtxAuthResult> outcomes = new ArrayList<>();
            for (Future<MediaMtxAuthResult> result : results) {
                outcomes.add(result.get(20, TimeUnit.SECONDS));
            }

            assertThat(outcomes).filteredOn(MediaMtxAuthResult::allowed).hasSize(1);
            assertThat(outcomes).filteredOn(r -> !r.allowed())
                    .allSatisfy(r -> assertThat(r).isIn(MediaMtxAuthResult.DENIED_CONFLICT,
                            MediaMtxAuthResult.DENIED_CREDENTIAL));
            String winner = connections.get(outcomes.indexOf(MediaMtxAuthResult.ALLOWED));
            StreamSession after = repository.findById(SESSION).orElseThrow();
            assertThat(after.getStatus()).isEqualTo(StreamSessionStatus.CONNECTING);
            assertThat(after.getConnectionId()).isEqualTo(winner);
            assertThat(after.getVersion()).isEqualTo(1L);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void mustBeCalledOutsideATransaction() {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);

        assertThatThrownBy(() -> tx.executeWithoutResult(status -> offer(UUID.randomUUID().toString())))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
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
