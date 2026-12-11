package com.yhs.livestreaming.streaming.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.global.persistence.GlobalJpaConfig;
import com.yhs.livestreaming.streaming.domain.StreamSession;
import com.yhs.livestreaming.streaming.domain.StreamSessionStatus;
import com.yhs.livestreaming.streaming.out.StreamSessionRepositoryAdapter;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * ST-T036·ST-T038: 같은 방송의 새 세션 요청은 PREPARING만 한 트랜잭션에서 닫고(만료 전 CLOSED, 만료 FAILED) 새 세션을 만든다(UPDATE→INSERT 순서,
 * ST-D012). CONNECTING·ACTIVE·STOPPING이면 거부하고 기존 세션을 바꾸지 않는다. 대체와 CONNECTING 전환의 경쟁, 동시 생성(ST-T005 ST-W07 몫),
 * 새 INSERT 실패 때 기존 PREPARING 종료의 롤백을 실제 PostgreSQL로 본다. 경쟁은 한쪽 트랜잭션을 커밋 전에 붙잡아 두고 다른 쪽이 행 잠금을
 * 기다리게 한 뒤 놓는 방식으로 순서를 정한다(BC-D072 (4)처럼 고른 순서만 증명한다).
 */
@DataJpaTest(properties = {"spring.jpa.hibernate.ddl-auto=validate",
        "spring.jpa.properties.hibernate.session_factory.statement_inspector="
                + "com.yhs.livestreaming.streaming.app.StreamSessionServiceIntegrationTest$CapturedSql"})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({StreamSessionService.class, StreamSessionRepositoryAdapter.class, GlobalJpaConfig.class,
        StreamSessionServiceIntegrationTest.FixedClock.class})
@Testcontainers
class StreamSessionServiceIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private static final Instant NOW = Instant.parse("2026-12-07T05:00:00Z");
    private static final long BROADCAST = 10L;
    private static final long PUBLISHER = 20L;
    private static final UUID OLD = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID NEW = UUID.fromString("00000000-0000-4000-8000-000000000002");
    private static final UUID OTHER = UUID.fromString("00000000-0000-4000-8000-000000000003");
    private static final String OLD_HASH = "1".repeat(64);
    private static final String NEW_HASH = "2".repeat(64);
    private static final String OTHER_HASH = "3".repeat(64);

    @TestConfiguration(proxyBeanMethods = false)
    static class FixedClock {
        @Bean
        Clock clock() {
            return Clock.fixed(NOW, ZoneOffset.UTC);
        }
    }

    /** Hibernate가 실행한 SQL을 순서대로 모은다(테스트 전용). */
    public static class CapturedSql implements StatementInspector {
        private static final List<String> STATEMENTS = new ArrayList<>();

        @Override
        public String inspect(String sql) {
            synchronized (STATEMENTS) {
                STATEMENTS.add(sql.toLowerCase());
            }
            return sql;
        }

        static void clear() {
            synchronized (STATEMENTS) {
                STATEMENTS.clear();
            }
        }

        static List<String> writes() {
            synchronized (STATEMENTS) {
                return STATEMENTS.stream()
                        .filter(sql -> sql.startsWith("update stream_sessions") || sql.startsWith("insert into stream_sessions"))
                        .toList();
            }
        }
    }

    @Autowired
    private StreamSessionService service;

    @Autowired
    private StreamSessionRepository repository;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @BeforeEach
    void clearSql() {
        CapturedSql.clear();
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM stream_sessions");
    }

    private StreamSessionOpenResult openNew() {
        return service.open(NEW, BROADCAST, PUBLISHER, NEW_HASH, NOW.plusSeconds(300));
    }

    private void savePreparing(Instant credentialExpiresAt) {
        repository.save(StreamSession.prepare(OLD, BROADCAST, PUBLISHER, OLD_HASH, credentialExpiresAt));
    }

    private StreamSessionStatus statusOf(UUID id) {
        return repository.findById(id).orElseThrow().getStatus();
    }

    @Test
    void createsWhenNoValidSessionExists() {
        assertThat(openNew()).isEqualTo(StreamSessionOpenResult.CREATED);

        StreamSession created = repository.findById(NEW).orElseThrow();
        assertThat(created.getStatus()).isEqualTo(StreamSessionStatus.PREPARING);
        assertThat(created.getCredentialHash()).isEqualTo(NEW_HASH);
    }

    @Test
    void replacesUnexpiredPreparingWithClosedThenInserts() {
        savePreparing(NOW.plusSeconds(1));
        CapturedSql.clear();

        assertThat(openNew()).isEqualTo(StreamSessionOpenResult.CREATED);

        StreamSession old = repository.findById(OLD).orElseThrow();
        assertThat(old.getStatus()).isEqualTo(StreamSessionStatus.CLOSED);
        assertThat(old.getEndedAt()).isEqualTo(NOW);
        assertThat(statusOf(NEW)).isEqualTo(StreamSessionStatus.PREPARING);
        List<String> writes = CapturedSql.writes();
        assertThat(writes).hasSize(2);
        assertThat(writes.get(0)).startsWith("update stream_sessions");
        assertThat(writes.get(1)).startsWith("insert into stream_sessions");
    }

    @Test
    void replacesExpiredPreparingWithFailed() {
        savePreparing(NOW); // now == expiresAt이면 만료(ST-D013)

        assertThat(openNew()).isEqualTo(StreamSessionOpenResult.CREATED);

        assertThat(statusOf(OLD)).isEqualTo(StreamSessionStatus.FAILED);
        assertThat(statusOf(NEW)).isEqualTo(StreamSessionStatus.PREPARING);
    }

    @ParameterizedTest
    @EnumSource(value = StreamSessionStatus.class, names = {"CONNECTING", "ACTIVE", "STOPPING"})
    void rejectsWhenConnectingOrLaterSessionExists(StreamSessionStatus inUse) {
        StreamSession old = StreamSession.prepare(OLD, BROADCAST, PUBLISHER, OLD_HASH, NOW.minusSeconds(60));
        old.markConnecting("mtx-1");
        if (inUse != StreamSessionStatus.CONNECTING) {
            old.markActive(NOW.minusSeconds(30));
        }
        if (inUse == StreamSessionStatus.STOPPING) {
            old.requestStop();
        }
        repository.save(old);
        long versionBefore = repository.findById(OLD).orElseThrow().getVersion();

        assertThat(openNew()).isEqualTo(StreamSessionOpenResult.IN_USE);

        StreamSession after = repository.findById(OLD).orElseThrow();
        assertThat(after.getStatus()).isEqualTo(inUse);
        assertThat(after.getVersion()).isEqualTo(versionBefore);
        assertThat(repository.findById(NEW)).isEmpty();
    }

    @Test
    void endedSessionsAreNotReplacedOrCounted() {
        StreamSession old = StreamSession.prepare(OLD, BROADCAST, PUBLISHER, OLD_HASH, NOW.plusSeconds(60));
        old.close(NOW.minusSeconds(1));
        repository.save(old);

        assertThat(openNew()).isEqualTo(StreamSessionOpenResult.CREATED);
        assertThat(statusOf(OLD)).isEqualTo(StreamSessionStatus.CLOSED);
    }

    @Test
    void rollsBackPreparingCloseWhenNewInsertFails() {
        savePreparing(NOW.plusSeconds(60));
        StreamSession other = StreamSession.prepare(OTHER, 99L, PUBLISHER, NEW_HASH, NOW.plusSeconds(60));
        other.close(NOW.minusSeconds(1));
        repository.save(other); // 새 세션과 같은 자격증명 해시 → INSERT가 uk_stream_sessions_credential_hash로 실패
        CapturedSql.clear();

        assertThatThrownBy(this::openNew).isInstanceOf(DataIntegrityViolationException.class);

        // 기존 PREPARING 닫기 UPDATE가 실제로 먼저 실행된 뒤 INSERT가 실패했고, 그 UPDATE가 함께 롤백됐다
        List<String> writes = CapturedSql.writes();
        assertThat(writes).hasSize(2);
        assertThat(writes.get(0)).startsWith("update stream_sessions");
        assertThat(writes.get(1)).startsWith("insert into stream_sessions");
        StreamSession old = repository.findById(OLD).orElseThrow();
        assertThat(old.getStatus()).isEqualTo(StreamSessionStatus.PREPARING);
        assertThat(old.getEndedAt()).isNull();
        assertThat(repository.findById(NEW)).isEmpty();
    }

    @Test
    void mustBeCalledOutsideATransaction() {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);

        assertThatThrownBy(() -> tx.executeWithoutResult(status -> openNew()))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void concurrentCreateLosesOnPartialUniqueAsConflict() throws Exception {
        CountDownLatch inserted = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<Void> holder = CompletableFuture.runAsync(() -> new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> {
                    repository.saveAndFlush(
                            StreamSession.prepare(OTHER, BROADCAST, PUBLISHER, OTHER_HASH, NOW.plusSeconds(300)));
                    inserted.countDown();
                    await(release);
                }));
        await(inserted);

        CompletableFuture<StreamSessionOpenResult> contender = CompletableFuture.supplyAsync(this::openNew);
        awaitLockWaiters(1);
        release.countDown();
        holder.get(10, TimeUnit.SECONDS);

        assertThat(contender.get(10, TimeUnit.SECONDS)).isEqualTo(StreamSessionOpenResult.CONFLICT);
        assertThat(statusOf(OTHER)).isEqualTo(StreamSessionStatus.PREPARING);
        assertThat(repository.findById(NEW)).isEmpty();
    }

    @Test
    void connectingCommittedFirstMakesReplacementConflict() throws Exception {
        savePreparing(NOW.plusSeconds(60));
        CountDownLatch connecting = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<Void> holder = CompletableFuture.runAsync(() -> new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> {
                    StreamSession session = repository.findById(OLD).orElseThrow();
                    session.markConnecting("mtx-1");
                    repository.saveAndFlush(session);
                    connecting.countDown();
                    await(release);
                }));
        await(connecting);

        CompletableFuture<StreamSessionOpenResult> replacer = CompletableFuture.supplyAsync(this::openNew);
        awaitLockWaiters(1);
        release.countDown();
        holder.get(10, TimeUnit.SECONDS);

        assertThat(replacer.get(10, TimeUnit.SECONDS)).isEqualTo(StreamSessionOpenResult.CONFLICT);
        assertThat(statusOf(OLD)).isEqualTo(StreamSessionStatus.CONNECTING);
        assertThat(repository.findById(NEW)).isEmpty();
    }

    @Test
    void replacementCommittedFirstMakesConnectingFail() throws Exception {
        savePreparing(NOW.plusSeconds(60));
        StreamSession staleCopy = repository.findById(OLD).orElseThrow(); // 인증 쪽이 대체 전에 읽은 사본

        assertThat(openNew()).isEqualTo(StreamSessionOpenResult.CREATED);
        staleCopy.markConnecting("mtx-1");

        assertThatThrownBy(() -> repository.save(staleCopy)).isInstanceOf(ObjectOptimisticLockingFailureException.class);
        assertThat(statusOf(OLD)).isEqualTo(StreamSessionStatus.CLOSED);
        assertThat(statusOf(NEW)).isEqualTo(StreamSessionStatus.PREPARING);
    }

    // ---- CONNECTING 고착 대체 (ST-T038, ST-D023 (2)·(3)) ----

    private static final String CONN = "6b1f2a3c-4d5e-4f60-8a7b-9c0d1e2f3a4b";

    private void saveConnecting(Instant credentialExpiresAt) {
        StreamSession old = StreamSession.prepare(OLD, BROADCAST, PUBLISHER, OLD_HASH, credentialExpiresAt);
        old.markConnecting(CONN);
        repository.save(old);
    }

    private StreamSessionOpenResult openReplacing(UUID expectedId, String expectedConnection) {
        return service.open(NEW, BROADCAST, PUBLISHER, NEW_HASH, NOW.plusSeconds(300),
                new SessionReplacement(expectedId, StreamSessionStatus.CONNECTING, expectedConnection, false));
    }

    @Test
    void replacesExpiredConnectingWithFailedThenInsertsWhenRecheckMatches() {
        saveConnecting(NOW); // now == expiresAt이면 만료
        CapturedSql.clear();

        assertThat(openReplacing(OLD, CONN)).isEqualTo(StreamSessionOpenResult.CREATED);

        StreamSession old = repository.findById(OLD).orElseThrow();
        assertThat(old.getStatus()).isEqualTo(StreamSessionStatus.FAILED);
        assertThat(old.getEndedAt()).isEqualTo(NOW);
        assertThat(statusOf(NEW)).isEqualTo(StreamSessionStatus.PREPARING);
        List<String> writes = CapturedSql.writes();
        assertThat(writes).hasSize(2);
        assertThat(writes.get(0)).startsWith("update stream_sessions");
        assertThat(writes.get(1)).startsWith("insert into stream_sessions");
    }

    @Test
    void keepsConnectingWhenRecheckFindsUnexpiredCredential() {
        saveConnecting(NOW.plusNanos(1_000)); // 1마이크로초 남음
        assertKeptConnecting(openReplacing(OLD, CONN));
    }

    @Test
    void keepsConnectingWhenRecheckFindsDifferentConnection() {
        saveConnecting(NOW.minusSeconds(60));
        assertKeptConnecting(openReplacing(OLD, "00000000-0000-4000-8000-0000000000ff"));
    }

    @Test
    void keepsConnectingWhenRecheckFindsDifferentSession() {
        saveConnecting(NOW.minusSeconds(60));
        assertKeptConnecting(openReplacing(OTHER, CONN));
    }

    @ParameterizedTest
    @EnumSource(value = StreamSessionStatus.class, names = {"ACTIVE", "STOPPING"})
    void keepsSessionWhenRecheckFindsItMovedPastConnecting(StreamSessionStatus moved) {
        StreamSession old = StreamSession.prepare(OLD, BROADCAST, PUBLISHER, OLD_HASH, NOW.minusSeconds(60));
        old.markConnecting(CONN);
        old.markActive(NOW.minusSeconds(30));
        if (moved == StreamSessionStatus.STOPPING) {
            old.requestStop();
        }
        repository.save(old);

        assertThat(openReplacing(OLD, CONN)).isEqualTo(StreamSessionOpenResult.IN_USE);
        assertThat(statusOf(OLD)).isEqualTo(moved);
        assertThat(repository.findById(NEW)).isEmpty();
    }

    @Test
    void replacementTargetIsIgnoredWhenExistingIsPreparing() {
        savePreparing(NOW.plusSeconds(60));

        assertThat(openReplacing(OLD, CONN)).isEqualTo(StreamSessionOpenResult.CREATED);
        assertThat(statusOf(OLD)).isEqualTo(StreamSessionStatus.CLOSED);
    }

    @Test
    void rollsBackConnectingFailWhenNewInsertFails() {
        saveConnecting(NOW.minusSeconds(60));
        StreamSession other = StreamSession.prepare(OTHER, 99L, PUBLISHER, NEW_HASH, NOW.plusSeconds(60));
        other.close(NOW.minusSeconds(1));
        repository.save(other); // 새 세션과 같은 자격증명 해시 → INSERT 실패
        CapturedSql.clear();

        assertThatThrownBy(() -> openReplacing(OLD, CONN)).isInstanceOf(DataIntegrityViolationException.class);

        List<String> writes = CapturedSql.writes();
        assertThat(writes).hasSize(2);
        assertThat(writes.get(0)).startsWith("update stream_sessions");
        assertThat(writes.get(1)).startsWith("insert into stream_sessions");
        StreamSession old = repository.findById(OLD).orElseThrow();
        assertThat(old.getStatus()).isEqualTo(StreamSessionStatus.CONNECTING);
        assertThat(old.getConnectionId()).isEqualTo(CONN);
        assertThat(old.getEndedAt()).isNull();
        assertThat(repository.findById(NEW)).isEmpty();
    }

    @Test
    void concurrentReplacementCommittedFirstMakesOtherReplacementConflict() throws Exception {
        saveConnecting(NOW.minusSeconds(60));
        assertOtherTransitionWins(session -> session.fail(NOW), StreamSessionStatus.FAILED);
    }

    @Test
    void publishConfirmationCommittedFirstMakesReplacementConflict() throws Exception {
        saveConnecting(NOW.minusSeconds(60));
        assertOtherTransitionWins(session -> session.markActive(NOW), StreamSessionStatus.ACTIVE);
    }

    /** 다른 트랜잭션이 같은 행을 먼저 바꾸고 커밋하면 대체는 낙관적 잠금으로 지고 아무것도 바꾸지 않는다. */
    private void assertOtherTransitionWins(java.util.function.Consumer<StreamSession> transition,
                                           StreamSessionStatus expected) throws Exception {
        assertOtherTransitionWins(transition, expected, () -> openReplacing(OLD, CONN));
    }

    private void assertOtherTransitionWins(java.util.function.Consumer<StreamSession> transition,
                                           StreamSessionStatus expected,
                                           java.util.function.Supplier<StreamSessionOpenResult> replacement)
            throws Exception {
        CountDownLatch changed = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<Void> holder = CompletableFuture.runAsync(() -> new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> {
                    StreamSession session = repository.findById(OLD).orElseThrow();
                    transition.accept(session);
                    repository.saveAndFlush(session);
                    changed.countDown();
                    await(release);
                }));
        await(changed);

        CompletableFuture<StreamSessionOpenResult> replacer = CompletableFuture.supplyAsync(replacement);
        awaitLockWaiters(1);
        release.countDown();
        holder.get(10, TimeUnit.SECONDS);

        assertThat(replacer.get(10, TimeUnit.SECONDS)).isEqualTo(StreamSessionOpenResult.CONFLICT);
        assertThat(statusOf(OLD)).isEqualTo(expected);
        assertThat(repository.findById(NEW)).isEmpty();
    }

    // ---- 재연결 대체 (ST-T043·ST-T044, ST-D033) ----

    private StreamSessionOpenResult reconnectReplacing(UUID id, StreamSessionStatus status, String connection) {
        return service.open(NEW, BROADCAST, PUBLISHER, NEW_HASH, NOW.plusSeconds(300),
                new SessionReplacement(id, status, connection, true));
    }

    /** 자격증명이 만료되지 않은 옛 세션. */
    private void saveOld(StreamSessionStatus status) {
        StreamSession old = StreamSession.prepare(OLD, BROADCAST, PUBLISHER, OLD_HASH, NOW.plusSeconds(200));
        old.markConnecting(CONN);
        if (status != StreamSessionStatus.CONNECTING) {
            old.markActive(NOW.minusSeconds(30));
        }
        if (status == StreamSessionStatus.STOPPING) {
            old.requestStop();
        }
        repository.save(old);
    }

    @ParameterizedTest
    @CsvSource({"CONNECTING,FAILED", "ACTIVE,CLOSED"})
    void reconnectEndsOldSessionThenInsertsNew(StreamSessionStatus status, StreamSessionStatus ended) {
        saveOld(status);
        CapturedSql.clear();

        assertThat(reconnectReplacing(OLD, status, CONN)).isEqualTo(StreamSessionOpenResult.CREATED);

        StreamSession old = repository.findById(OLD).orElseThrow();
        assertThat(old.getStatus()).isEqualTo(ended);
        assertThat(old.getEndedAt()).isEqualTo(NOW);
        assertThat(statusOf(NEW)).isEqualTo(StreamSessionStatus.PREPARING);
        List<String> writes = CapturedSql.writes();
        assertThat(writes).hasSize(2);
        assertThat(writes.get(0)).startsWith("update stream_sessions");
        assertThat(writes.get(1)).startsWith("insert into stream_sessions");
    }

    @ParameterizedTest
    @EnumSource(value = StreamSessionStatus.class, names = {"CONNECTING", "ACTIVE"})
    void reconnectRollsBackOldSessionEndWhenNewInsertFails(StreamSessionStatus status) {
        saveOld(status);
        StreamSession other = StreamSession.prepare(OTHER, 99L, PUBLISHER, NEW_HASH, NOW.plusSeconds(60));
        other.close(NOW.minusSeconds(1));
        repository.save(other); // 새 세션과 같은 자격증명 해시 → INSERT 실패
        CapturedSql.clear();

        assertThatThrownBy(() -> reconnectReplacing(OLD, status, CONN))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThat(CapturedSql.writes()).hasSize(2); // 종료 UPDATE까지 실행된 뒤 함께 롤백된다
        assertKept(status);
    }

    @ParameterizedTest
    @CsvSource({"00000000-0000-4000-8000-000000000003,ACTIVE,6b1f2a3c-4d5e-4f60-8a7b-9c0d1e2f3a4b",
            "00000000-0000-4000-8000-000000000001,CONNECTING,6b1f2a3c-4d5e-4f60-8a7b-9c0d1e2f3a4b",
            "00000000-0000-4000-8000-000000000001,ACTIVE,00000000-0000-4000-8000-0000000000ff"})
    void reconnectKeepsSessionWhenRecheckDiffers(UUID id, StreamSessionStatus status, String connection) {
        saveOld(StreamSessionStatus.ACTIVE);

        assertThat(reconnectReplacing(id, status, connection)).isEqualTo(StreamSessionOpenResult.IN_USE);
        assertKept(StreamSessionStatus.ACTIVE);
    }

    @Test
    void reconnectKeepsSessionThatMovedToStopping() {
        saveOld(StreamSessionStatus.STOPPING);

        assertThat(reconnectReplacing(OLD, StreamSessionStatus.ACTIVE, CONN)).isEqualTo(StreamSessionOpenResult.IN_USE);
        assertKept(StreamSessionStatus.STOPPING);
    }

    @Test
    void reconnectDoesNotReplacePreparingCreatedByAnotherReconnect() { // 옛 세션을 확인한 뒤 다른 요청이 먼저 대체했다
        saveOld(StreamSessionStatus.ACTIVE);
        assertThat(reconnectReplacing(OLD, StreamSessionStatus.ACTIVE, CONN)).isEqualTo(StreamSessionOpenResult.CREATED);

        StreamSessionOpenResult late = service.open(OTHER, BROADCAST, PUBLISHER, OTHER_HASH, NOW.plusSeconds(300),
                new SessionReplacement(OLD, StreamSessionStatus.ACTIVE, CONN, true));

        assertThat(late).isEqualTo(StreamSessionOpenResult.CONFLICT);
        assertThat(statusOf(NEW)).isEqualTo(StreamSessionStatus.PREPARING);
        assertThat(repository.findById(OTHER)).isEmpty();
    }

    @Test
    void reconnectLosingToCommittedTransitionIsConflict() throws Exception {
        saveOld(StreamSessionStatus.ACTIVE);
        assertOtherTransitionWins(session -> session.close(NOW), StreamSessionStatus.CLOSED,
                () -> reconnectReplacing(OLD, StreamSessionStatus.ACTIVE, CONN));
    }

    @ParameterizedTest
    @EnumSource(value = StreamSessionStatus.class, names = {"CONNECTING", "ACTIVE"}, mode = EnumSource.Mode.EXCLUDE)
    void replacementTargetMustBeConnectingOrActive(StreamSessionStatus status) {
        assertThatThrownBy(() -> new SessionReplacement(OLD, status, CONN, true))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void startCannotTargetActiveSession() { // 송출 준비는 만료 CONNECTING만 대체한다(ST-D023)
        assertThatThrownBy(() -> new SessionReplacement(OLD, StreamSessionStatus.ACTIVE, CONN, false))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private void assertKept(StreamSessionStatus status) {
        StreamSession old = repository.findById(OLD).orElseThrow();
        assertThat(old.getStatus()).isEqualTo(status);
        assertThat(old.getEndedAt()).isNull();
        assertThat(repository.findById(NEW)).isEmpty();
    }

    private void assertKeptConnecting(StreamSessionOpenResult result) {
        assertThat(result).isEqualTo(StreamSessionOpenResult.IN_USE);
        StreamSession old = repository.findById(OLD).orElseThrow();
        assertThat(old.getStatus()).isEqualTo(StreamSessionStatus.CONNECTING);
        assertThat(old.getEndedAt()).isNull();
        assertThat(repository.findById(NEW)).isEmpty();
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

    /** 다른 연결이 행·인덱스 잠금을 기다리기 시작할 때까지 기다린다. */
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
