package com.yhs.livestreaming.broadcast;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;

import com.yhs.livestreaming.broadcast.app.BroadcastAutoEndService;
import com.yhs.livestreaming.broadcast.app.BroadcastRepository;
import com.yhs.livestreaming.broadcast.app.BroadcastService;
import com.yhs.livestreaming.broadcast.app.api.BroadcastDeletedEvent;
import com.yhs.livestreaming.broadcast.app.api.BroadcastEndedEvent;
import com.yhs.livestreaming.broadcast.app.api.BroadcastInterruptedEvent;
import com.yhs.livestreaming.broadcast.app.api.BroadcastResumedEvent;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStartedEvent;
import com.yhs.livestreaming.broadcast.app.api.BroadcastTransitionApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastTransitionResult;
import com.yhs.livestreaming.broadcast.domain.Broadcast;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.hibernate.StaleObjectStateException;
import org.hibernate.StaleStateException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;
import testsupport.AppIntegrationTest;

/**
 * BC-T062: 실제 PostgreSQL에서 공개 전이 명령의 낙관적 잠금 경쟁. 진 요청은 롤백 뒤 CONFLICT(자동 재시도 없음)이고, 승리한 전이만
 * 커밋되며 그 이벤트만 AFTER_COMMIT으로 소비된다(BC-D052·D053). BC-T067·T027(BC-W09 기본): 재연결·종료·중단 경쟁과 사용한 세션
 * 이력(BC-D059). BC-T024(BC-W10 기본): 만료와 재연결의 경쟁(BC-D062). 운영 코드에 테스트용 이음새를 두지 않는다.
 */
@SpringBootTest
@AppIntegrationTest
@Import(BroadcastLifecycleConcurrencyIntegrationTest.ProbeConfiguration.class)
class BroadcastLifecycleConcurrencyIntegrationTest {

    private static final int WAIT_SECONDS = 15;

    @Autowired
    private BroadcastTransitionApi transitions;
    @Autowired
    private BroadcastService crud;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private RaceProbe probe;
    @Autowired
    private BroadcastAutoEndService autoEnd;

    // 조회를 대체하지 않는다. 실제 SELECT 직후 진 요청 스레드만 대기시켜 두 요청이 같은 version을 읽게 한다.
    @MockitoSpyBean
    private BroadcastRepository broadcasts;

    /** 시스템 시각을 그대로 주되, 지정한 스레드의 첫 시각 읽기 직후 멈출 수 있는 Clock(PR #82 CodeRabbit 2차 재현용). */
    @TestBean(name = "clock")
    private Clock clock;

    private static final PausingClock PAUSING_CLOCK = new PausingClock();

    static Clock clock() {
        return PAUSING_CLOCK;
    }

    private ExecutorService executor;
    private long owner;
    private long id;

    @BeforeEach
    void setUp() {
        probe.clear();
        executor = Executors.newFixedThreadPool(2);
        owner = jdbc.queryForObject("INSERT INTO members (username, password_hash, email, email_verified, nickname, role, "
                + "account_type, account_status, created_at, updated_at) VALUES ('owner01', 'x', 'owner@example.com', "
                + "true, '방송자', 'USER', 'LOCAL', 'ACTIVE', now(), now()) RETURNING id", Long.class);
        id = jdbc.queryForObject("INSERT INTO broadcasts (owner_id, title, stream_path_id, status, version, created_at, "
                + "updated_at) VALUES (?, '원본', ?, 'READY', 0, now(), now()) RETURNING id", Long.class,
                owner, UUID.randomUUID().toString().replace("-", ""));
    }

    @AfterEach
    void cleanUp() throws InterruptedException {
        probe.clear();
        executor.shutdownNow();
        assertThat(executor.awaitTermination(20, TimeUnit.SECONDS)).isTrue();
        jdbc.update("DELETE FROM broadcast_stream_sessions");
        jdbc.update("DELETE FROM broadcasts");
        jdbc.update("DELETE FROM members");
    }

    // ---- 실제 예외 타입 확인 ----

    @Test
    void commitTimeFlushOfStaleVersionThrowsObjectOptimisticLockingFailure() {
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);

        assertThatThrownBy(() -> transaction.executeWithoutResult(tx -> {
            Broadcast loaded = broadcasts.findActiveById(id).orElseThrow();
            loaded.updateDetails("이 트랜잭션 수정", null);
            commitCompetitorAndAwait(() -> jdbc.update(
                    "UPDATE broadcasts SET title = '경쟁 커밋', version = version + 1 WHERE id = ?", id));
        })).isInstanceOf(ObjectOptimisticLockingFailureException.class) // 실제 확인: commit flush의 UPDATE ... version=? 0행
                .hasCauseInstanceOf(StaleObjectStateException.class)
                .hasRootCauseInstanceOf(StaleStateException.class);

        assertThat(row().get("title")).isEqualTo("경쟁 커밋");
        assertThat(row().get("version")).isEqualTo(1L);
    }

    // ---- BEFORE_COMMIT 경쟁: 같은 version을 읽은 뒤 경쟁 트랜잭션이 먼저 커밋 → 우리 commit flush가 실제로 충돌 ----

    @Test
    void competitorCommittingBeforeOurCommitMakesConfirmPublishConflictAndRollBack() {
        UUID session = UUID.randomUUID();
        probe.beforeCommit.set(() -> commitCompetitorAndAwait(() -> {
            probe.versionSeenByCompetitor.set(currentVersion());
            crud.update(id, owner, "경쟁 수정", null);
        }));

        BroadcastTransitionResult result = transitions.confirmPublish(id, owner, session);

        assertThat(probe.beforeCommitRuns.get()).isEqualTo(1);
        assertThat(probe.versionSeenByCompetitor.get()).isZero(); // 경쟁 트랜잭션도 같은 version 0을 봤다.
        assertThat(result).isEqualTo(BroadcastTransitionResult.CONFLICT);
        Map<String, Object> row = row();
        assertThat(row.get("status")).isEqualTo("READY"); // 우리 전이는 롤백
        assertThat(row.get("title")).isEqualTo("경쟁 수정"); // 경쟁 트랜잭션만 커밋
        assertThat(row.get("version")).isEqualTo(1L);
        assertThat(probe.started).isEmpty(); // 롤백된 전이의 이벤트는 소비되지 않는다.

        // 제목 수정이 이긴 뒤 재요청은 조건이 그대로라 CHANGED, 이벤트는 그 커밋에 대해 1회.
        assertThat(transitions.confirmPublish(id, owner, session)).isEqualTo(BroadcastTransitionResult.CHANGED);
        assertThat(row().get("version")).isEqualTo(2L);
        assertThat(probe.started).singleElement().extracting(BroadcastStartedEvent::streamSessionId).isEqualTo(session);
    }

    @Test
    void competitorCommittingBeforeOurCommitMakesInterruptConflictAndRollBack() {
        UUID session = UUID.randomUUID();
        makeLive(session);
        probe.beforeCommit.set(() -> commitCompetitorAndAwait(() -> {
            probe.versionSeenByCompetitor.set(currentVersion());
            crud.update(id, owner, "경쟁 수정", null);
        }));

        assertThat(transitions.interrupt(id, session)).isEqualTo(BroadcastTransitionResult.CONFLICT);

        assertThat(probe.versionSeenByCompetitor.get()).isZero();
        assertThat(row().get("status")).isEqualTo("LIVE");
        assertThat(row().get("version")).isEqualTo(1L);
        assertThat(probe.interrupted).isEmpty();
        assertThat(transitions.interrupt(id, session)).isEqualTo(BroadcastTransitionResult.CHANGED);
        assertThat(probe.interrupted).hasSize(1);
    }

    // ---- 같은 version을 읽은 두 요청(stale read) 유형별 결과 ----

    @Test
    void duplicateConfirmOfSameSession() throws Exception {
        UUID session = UUID.randomUUID();

        BroadcastTransitionResult loser = race(() -> transitions.confirmPublish(id, owner, session),
                () -> assertThat(transitions.confirmPublish(id, owner, session)).isEqualTo(BroadcastTransitionResult.CHANGED));

        assertThat(loser).isEqualTo(BroadcastTransitionResult.CONFLICT);
        assertThat(transitions.confirmPublish(id, owner, session)).isEqualTo(BroadcastTransitionResult.ALREADY_APPLIED);
        assertThat(row().get("version")).isEqualTo(1L);
        assertThat(probe.started).hasSize(1);
    }

    @Test
    void confirmOfDifferentSessions() throws Exception {
        UUID winner = UUID.randomUUID();
        UUID other = UUID.randomUUID();

        BroadcastTransitionResult loser = race(() -> transitions.confirmPublish(id, owner, other),
                () -> assertThat(transitions.confirmPublish(id, owner, winner)).isEqualTo(BroadcastTransitionResult.CHANGED));

        assertThat(loser).isEqualTo(BroadcastTransitionResult.CONFLICT);
        assertThat(transitions.confirmPublish(id, owner, other)).isEqualTo(BroadcastTransitionResult.REJECTED);
        assertThat(row().get("active_stream_session_id")).isEqualTo(winner);
        assertThat(probe.started).singleElement().extracting(BroadcastStartedEvent::streamSessionId).isEqualTo(winner);
    }

    @Test
    void confirmLosingToDeletion() throws Exception {
        BroadcastTransitionResult loser = race(() -> transitions.confirmPublish(id, owner, UUID.randomUUID()),
                () -> crud.delete(id, owner));

        assertThat(loser).isEqualTo(BroadcastTransitionResult.CONFLICT);
        assertThat(transitions.confirmPublish(id, owner, UUID.randomUUID())).isEqualTo(BroadcastTransitionResult.NOT_FOUND);
        assertThat(row().get("status")).isEqualTo("READY");
        assertThat(row().get("deleted_at")).isNotNull();
        assertThat(probe.started).isEmpty();
        assertThat(probe.deleted).hasSize(1);
    }

    @Test
    void confirmLosingToTitleUpdateSucceedsOnRetry() throws Exception {
        UUID session = UUID.randomUUID();

        BroadcastTransitionResult loser = race(() -> transitions.confirmPublish(id, owner, session),
                () -> crud.update(id, owner, "경쟁 수정", null));

        assertThat(loser).isEqualTo(BroadcastTransitionResult.CONFLICT);
        assertThat(row().get("status")).isEqualTo("READY");
        assertThat(probe.started).isEmpty();
        assertThat(transitions.confirmPublish(id, owner, session)).isEqualTo(BroadcastTransitionResult.CHANGED);
        assertThat(row().get("title")).isEqualTo("경쟁 수정");
        assertThat(probe.started).hasSize(1);
    }

    @Test
    void duplicateInterruptOfSameSession() throws Exception {
        UUID session = UUID.randomUUID();
        makeLive(session);

        BroadcastTransitionResult loser = race(() -> transitions.interrupt(id, session),
                () -> assertThat(transitions.interrupt(id, session)).isEqualTo(BroadcastTransitionResult.CHANGED));

        assertThat(loser).isEqualTo(BroadcastTransitionResult.CONFLICT);
        assertThat(transitions.interrupt(id, session)).isEqualTo(BroadcastTransitionResult.ALREADY_APPLIED);
        assertThat(probe.interrupted).hasSize(1);
    }

    @Test
    void interruptLosingToTitleUpdateSucceedsOnRetry() throws Exception {
        UUID session = UUID.randomUUID();
        makeLive(session);

        BroadcastTransitionResult loser = race(() -> transitions.interrupt(id, session),
                () -> crud.update(id, owner, "경쟁 수정", null));

        assertThat(loser).isEqualTo(BroadcastTransitionResult.CONFLICT);
        assertThat(row().get("status")).isEqualTo("LIVE");
        assertThat(probe.interrupted).isEmpty();
        assertThat(transitions.interrupt(id, session)).isEqualTo(BroadcastTransitionResult.CHANGED);
        assertThat(probe.interrupted).hasSize(1);
    }

    // ---- BC-W09: BEFORE_COMMIT 경쟁(같은 version을 읽은 뒤 경쟁 전이가 먼저 커밋 → 우리 commit flush의 version 검사 충돌) ----

    @Test
    void sameNewSessionReconnectingConcurrentlyCommitsOnceAndLoserLeavesNoHistory() {
        UUID first = interruptedAfterStart();
        UUID second = UUID.randomUUID();
        AtomicReference<BroadcastTransitionResult> competitor = competeBeforeCommit(
                () -> transitions.confirmPublish(id, owner, second));

        assertThat(transitions.confirmPublish(id, owner, second)).isEqualTo(BroadcastTransitionResult.CONFLICT);

        assertThat(competitor.get()).isEqualTo(BroadcastTransitionResult.CHANGED);
        assertThat(row().get("version")).isEqualTo(3L);
        assertThat(usedSessions()).containsExactlyInAnyOrder(first, second);
        assertThat(probe.resumed).hasSize(1);
        assertThat(transitions.confirmPublish(id, owner, second)).isEqualTo(BroadcastTransitionResult.ALREADY_APPLIED);
    }

    @Test
    void differentNewSessionsReconnectingConcurrentlyKeepOnlyTheWinner() {
        UUID first = interruptedAfterStart();
        UUID winner = UUID.randomUUID();
        UUID loser = UUID.randomUUID();
        competeBeforeCommit(() -> transitions.confirmPublish(id, owner, winner));

        assertThat(transitions.confirmPublish(id, owner, loser)).isEqualTo(BroadcastTransitionResult.CONFLICT);

        assertThat(row().get("active_stream_session_id")).isEqualTo(winner);
        assertThat(usedSessions()).containsExactlyInAnyOrder(first, winner);
        assertThat(probe.resumed).singleElement().extracting(BroadcastResumedEvent::streamSessionId).isEqualTo(winner);
        // 재시도는 최신 상태(다른 세션의 LIVE)로 판정: 전이 거부, 이력 추가 없음
        assertThat(transitions.confirmPublish(id, owner, loser)).isEqualTo(BroadcastTransitionResult.REJECTED);
        assertThat(usedSessions()).hasSize(2);
    }

    @Test
    void reconnectLosingToEndLeavesEndedWithoutHistoryOrResumed() {
        UUID first = interruptedAfterStart();
        AtomicReference<BroadcastTransitionResult> competitor = competeBeforeCommit(() -> transitions.end(id, owner));

        assertThat(transitions.confirmPublish(id, owner, UUID.randomUUID())).isEqualTo(BroadcastTransitionResult.CONFLICT);

        assertThat(competitor.get()).isEqualTo(BroadcastTransitionResult.CHANGED);
        assertThat(row().get("status")).isEqualTo("ENDED");
        assertThat(usedSessions()).containsExactly(first);
        assertThat(probe.resumed).isEmpty();
        assertThat(probe.ended).singleElement().extracting(BroadcastEndedEvent::streamSessionId).isEqualTo(first);
    }

    @Test
    void endLosingToReconnectRollsBackAndRetryEndsTheResumedBroadcast() {
        interruptedAfterStart();
        UUID second = UUID.randomUUID();
        competeBeforeCommit(() -> transitions.confirmPublish(id, owner, second));

        assertThat(transitions.end(id, owner)).isEqualTo(BroadcastTransitionResult.CONFLICT);

        assertThat(row().get("status")).isEqualTo("LIVE");
        assertThat(probe.ended).isEmpty();
        assertThat(transitions.end(id, owner)).isEqualTo(BroadcastTransitionResult.CHANGED);
        assertThat(probe.ended).singleElement().extracting(BroadcastEndedEvent::streamSessionId).isEqualTo(second);
    }

    @Test
    void interruptLosingToEndIsIgnoredOnRetry() { // BC-T027 기본
        UUID session = UUID.randomUUID();
        assertThat(transitions.confirmPublish(id, owner, session)).isEqualTo(BroadcastTransitionResult.CHANGED);
        competeBeforeCommit(() -> transitions.end(id, owner));

        assertThat(transitions.interrupt(id, session)).isEqualTo(BroadcastTransitionResult.CONFLICT);

        assertThat(row().get("status")).isEqualTo("ENDED");
        assertThat(transitions.interrupt(id, session)).isEqualTo(BroadcastTransitionResult.STALE_IGNORED);
        assertThat(probe.interrupted).isEmpty();
        assertThat(probe.ended).hasSize(1);
    }

    @Test
    void endLosingToInterruptRollsBackAndRetryEndsInterrupted() { // BC-T027 기본
        UUID session = UUID.randomUUID();
        assertThat(transitions.confirmPublish(id, owner, session)).isEqualTo(BroadcastTransitionResult.CHANGED);
        competeBeforeCommit(() -> transitions.interrupt(id, session));

        assertThat(transitions.end(id, owner)).isEqualTo(BroadcastTransitionResult.CONFLICT);

        assertThat(row().get("status")).isEqualTo("INTERRUPTED");
        assertThat(probe.ended).isEmpty();
        assertThat(transitions.end(id, owner)).isEqualTo(BroadcastTransitionResult.CHANGED);
        assertThat(probe.interrupted).hasSize(1);
        assertThat(probe.ended).hasSize(1);
    }

    // ---- PR #82 CodeRabbit 2차: Entity 조회 뒤 이력 지연 로딩 전에 경쟁 재연결이 커밋되는 interleaving ----

    @Test
    void endLosingToReconnectCommittedAfterItsClockReadIsConflict() throws Exception {
        UUID first = interruptedAfterStart();
        UUID second = UUID.randomUUID();

        BroadcastTransitionResult result = raceAfterClockRead(() -> transitions.end(id, owner),
                () -> assertThat(transitions.confirmPublish(id, owner, second))
                        .isEqualTo(BroadcastTransitionResult.CHANGED));

        assertThat(result).isEqualTo(BroadcastTransitionResult.CONFLICT);
        assertThat(row().get("status")).isEqualTo("LIVE");
        assertThat(row().get("active_stream_session_id")).isEqualTo(second);
        assertThat(usedSessions()).containsExactlyInAnyOrder(first, second);
        assertThat(probe.resumed).hasSize(1);
        assertThat(probe.ended).isEmpty();
    }

    @Test
    void sameNewSessionReconnectReadingHistoryAfterWinnerCommitIsConflict() throws Exception {
        UUID first = interruptedAfterStart();
        UUID second = UUID.randomUUID();

        BroadcastTransitionResult result = race(() -> transitions.confirmPublish(id, owner, second),
                () -> assertThat(transitions.confirmPublish(id, owner, second))
                        .isEqualTo(BroadcastTransitionResult.CHANGED));

        assertThat(result).isEqualTo(BroadcastTransitionResult.CONFLICT);
        assertThat(row().get("version")).isEqualTo(3L);
        assertThat(usedSessions()).containsExactlyInAnyOrder(first, second);
        assertThat(probe.resumed).hasSize(1);
    }

    // ---- BC-T024: 만료(자동 종료)와 재연결의 기본 경쟁 (BC-W10, BC-D062) ----

    @Test
    void reconnectLosingToExpiryIsConflictAndOnlyEndedIsCommitted() throws Exception {
        UUID first = interruptedAfterStart();
        // 마감을 곧 오도록 당긴다(중단 < 마감 불변식 유지). 재연결은 마감 전에 시각을 읽고, 만료는 마감 뒤에 커밋한다.
        Instant deadline = jdbc.queryForObject("UPDATE broadcasts SET reconnect_deadline_at = "
                + "date_trunc('milliseconds', clock_timestamp() + interval '1500 milliseconds') WHERE id = ? "
                + "RETURNING reconnect_deadline_at", java.sql.Timestamp.class, id).toInstant();

        BroadcastTransitionResult result = raceAfterClockRead(() -> transitions.confirmPublish(id, owner,
                UUID.randomUUID()), () -> {
                    awaitPast(deadline);
                    autoEnd.runOnce();
                });

        assertThat(result).isEqualTo(BroadcastTransitionResult.CONFLICT);
        Map<String, Object> row = row();
        assertThat(row.get("status")).isEqualTo("ENDED");
        assertThat(((java.sql.Timestamp) row.get("ended_at")).toInstant()).isEqualTo(deadline);
        assertThat(usedSessions()).containsExactly(first);
        assertThat(probe.resumed).isEmpty();
        assertThat(probe.ended).singleElement().extracting(BroadcastEndedEvent::occurredAt).isEqualTo(deadline);
    }

    @Test
    void expiryLosingToReconnectThatReadItsClockBeforeDeadlineChangesNothing() throws Exception {
        UUID first = interruptedAfterStart();
        UUID second = UUID.randomUUID();
        Instant deadline = jdbc.queryForObject("UPDATE broadcasts SET reconnect_deadline_at = "
                + "date_trunc('milliseconds', clock_timestamp() + interval '1500 milliseconds') WHERE id = ? "
                + "RETURNING reconnect_deadline_at", java.sql.Timestamp.class, id).toInstant();
        CountDownLatch expiryRead = new CountDownLatch(1);
        CountDownLatch reconnectCommitted = new CountDownLatch(1);
        AtomicReference<Thread> expiryThread = new AtomicReference<>();
        doAnswer(invocation -> {
            Object found = invocation.callRealMethod();
            if (Thread.currentThread() == expiryThread.get()) {
                expiryRead.countDown();
                if (!reconnectCommitted.await(WAIT_SECONDS, TimeUnit.SECONDS)) {
                    throw new AssertionError("reconnect did not finish");
                }
            }
            return found;
        }).when(broadcasts).findActiveWithSessionsById(eq(id));
        AtomicReference<Future<?>> expiry = new AtomicReference<>();
        try {
            // 재연결은 마감 전에 시각을 읽고 멈춘다. 그동안 마감이 지나 만료가 같은 version을 읽고 멈추면, 재연결이 먼저 커밋한다.
            BroadcastTransitionResult reconnect = raceAfterClockRead(
                    () -> transitions.confirmPublish(id, owner, second), () -> {
                        awaitPast(deadline);
                        expiry.set(executor.submit(() -> {
                            expiryThread.set(Thread.currentThread());
                            autoEnd.runOnce();
                        }));
                        try {
                            assertThat(expiryRead.await(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();
                        } catch (InterruptedException ex) {
                            Thread.currentThread().interrupt();
                            throw new IllegalStateException(ex);
                        }
                    });
            assertThat(reconnect).isEqualTo(BroadcastTransitionResult.CHANGED);
        } finally {
            reconnectCommitted.countDown();
        }
        expiry.get().get(WAIT_SECONDS, TimeUnit.SECONDS); // 만료는 낙관적 잠금 충돌(CONFLICT)로 롤백

        assertThat(row().get("status")).isEqualTo("LIVE");
        assertThat(row().get("active_stream_session_id")).isEqualTo(second);
        assertThat(row().get("ended_at")).isNull();
        assertThat(usedSessions()).containsExactlyInAnyOrder(first, second);
        assertThat(probe.resumed).hasSize(1);
        assertThat(probe.ended).isEmpty();
    }

    private static void awaitPast(Instant instant) {
        try {
            while (!Instant.now().isAfter(instant.plusMillis(50))) {
                Thread.sleep(20);
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }

    // ---- BC-T066: 이력 저장이 실제 DB 제약에 걸리면 상태 변경도 롤백 ----

    @Test
    void historyInsertViolatingUniqueRollsBackTheReconnectAndPropagates() {
        UUID first = interruptedAfterStart();
        UUID second = UUID.randomUUID();
        Map<String, Object> before = row();
        // 우리 판정 뒤 commit 전에 같은 (방송, 세션) 이력을 다른 트랜잭션이 커밋(version은 그대로)
        probe.beforeCommit.set(() -> commitCompetitorAndAwait(() -> jdbc.update(
                "INSERT INTO broadcast_stream_sessions (broadcast_id, stream_session_id, used_at) VALUES (?, ?, now())",
                id, second)));

        assertThatThrownBy(() -> transitions.confirmPublish(id, owner, second))
                .isInstanceOf(DataIntegrityViolationException.class); // CONFLICT 등 업무 결과로 바꾸지 않는다

        assertThat(row()).isEqualTo(before); // 상태·현재 세션·version 그대로
        assertThat(usedSessions()).containsExactlyInAnyOrder(first, second); // 경쟁 트랜잭션의 행만
        assertThat(probe.resumed).isEmpty();
    }

    private UUID interruptedAfterStart() {
        UUID first = UUID.randomUUID();
        assertThat(transitions.confirmPublish(id, owner, first)).isEqualTo(BroadcastTransitionResult.CHANGED);
        assertThat(transitions.interrupt(id, first)).isEqualTo(BroadcastTransitionResult.CHANGED);
        probe.clear();
        return first;
    }

    /** 우리 전이의 commit 직전에 경쟁 전이를 다른 스레드에서 커밋시키고, 그 결과를 돌려준다. */
    private AtomicReference<BroadcastTransitionResult> competeBeforeCommit(
            Callable<BroadcastTransitionResult> competitor) {
        AtomicReference<BroadcastTransitionResult> result = new AtomicReference<>();
        probe.beforeCommit.set(() -> commitCompetitorAndAwait(() -> {
            try {
                result.set(competitor.call());
            } catch (Exception ex) {
                throw new IllegalStateException(ex);
            }
        }));
        return result;
    }

    private List<UUID> usedSessions() {
        return jdbc.queryForList("SELECT stream_session_id FROM broadcast_stream_sessions WHERE broadcast_id = ?",
                UUID.class, id);
    }

    /**
     * 진 요청(staleCall)을 다른 스레드에서 시작해 실제 SELECT 직후 멈추고, 그동안 승리 요청을 커밋한 뒤 진 요청을 이어 간다.
     * 두 요청은 같은 version을 읽는다. 진 요청의 결과를 돌려준다.
     */
    private BroadcastTransitionResult race(Callable<BroadcastTransitionResult> staleCall, Runnable winner)
            throws Exception {
        CountDownLatch staleRead = new CountDownLatch(1);
        CountDownLatch winnerCommitted = new CountDownLatch(1);
        AtomicReference<Thread> staleThread = new AtomicReference<>();
        AtomicInteger staleReads = new AtomicInteger();
        doAnswer(invocation -> {
            Object found = invocation.callRealMethod();
            if (Thread.currentThread() == staleThread.get() && staleReads.getAndIncrement() == 0) {
                staleRead.countDown();
                if (!winnerCommitted.await(WAIT_SECONDS, TimeUnit.SECONDS)) {
                    throw new AssertionError("winning request did not finish");
                }
            }
            return found;
        }).when(broadcasts).findActiveWithSessionsById(eq(id));
        try {
            Future<BroadcastTransitionResult> stale = executor.submit(() -> {
                staleThread.set(Thread.currentThread());
                return staleCall.call();
            });
            assertThat(staleRead.await(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();
            winner.run();
            winnerCommitted.countDown();
            BroadcastTransitionResult result = stale.get(WAIT_SECONDS, TimeUnit.SECONDS);
            assertThat(staleReads.get()).isEqualTo(1); // 자동 재시도(다시 읽기) 없음
            return result;
        } finally {
            winnerCommitted.countDown();
            staleThread.set(null);
        }
    }

    /**
     * 진 요청(staleCall)을 다른 스레드에서 시작해 Entity 조회 뒤 첫 시각 읽기 직후 멈추고, 그동안 승리 요청을 커밋한 뒤 진 요청을
     * 이어 간다. 승리 요청의 시각은 진 요청의 시각보다 늦다. 진 요청의 결과를 돌려준다(예외는 그대로 전파).
     */
    private BroadcastTransitionResult raceAfterClockRead(Callable<BroadcastTransitionResult> staleCall, Runnable winner)
            throws Exception {
        CountDownLatch clockRead = new CountDownLatch(1);
        CountDownLatch winnerCommitted = new CountDownLatch(1);
        try {
            Future<BroadcastTransitionResult> stale = executor.submit(() -> {
                PAUSING_CLOCK.pauseAfterNextRead(Thread.currentThread(), clockRead, winnerCommitted);
                return staleCall.call();
            });
            assertThat(clockRead.await(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();
            winner.run();
            winnerCommitted.countDown();
            return stale.get(WAIT_SECONDS, TimeUnit.SECONDS);
        } finally {
            winnerCommitted.countDown();
            PAUSING_CLOCK.clear();
        }
    }

    static final class PausingClock extends Clock {

        private final AtomicReference<Thread> target = new AtomicReference<>();
        private volatile CountDownLatch read;
        private volatile CountDownLatch resume;

        void pauseAfterNextRead(Thread thread, CountDownLatch read, CountDownLatch resume) {
            this.read = read;
            this.resume = resume;
            target.set(thread);
        }

        void clear() {
            target.set(null);
        }

        @Override
        public Instant instant() {
            Instant now = Instant.now();
            if (target.compareAndSet(Thread.currentThread(), null)) {
                read.countDown();
                try {
                    if (!resume.await(WAIT_SECONDS, TimeUnit.SECONDS)) {
                        throw new AssertionError("winning request did not finish");
                    }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(ex);
                }
            }
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }

    /** 경쟁 트랜잭션을 다른 스레드(다른 커넥션)에서 커밋하고 끝날 때까지 기다린다. */
    private void commitCompetitorAndAwait(Runnable competitor) {
        try {
            executor.submit(competitor).get(WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (Exception ex) {
            throw new AssertionError("competitor transaction did not commit", ex);
        }
    }

    private long currentVersion() {
        return jdbc.queryForObject("SELECT version FROM broadcasts WHERE id = ?", Long.class, id);
    }

    private void makeLive(UUID session) {
        jdbc.update("UPDATE broadcasts SET status = 'LIVE', active_stream_session_id = ?, "
                + "started_at = now() - interval '1 minute' WHERE id = ?", session, id);
    }

    private Map<String, Object> row() {
        return jdbc.queryForMap("SELECT * FROM broadcasts WHERE id = ?", id);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ProbeConfiguration {
        @Bean
        RaceProbe raceProbe() {
            return new RaceProbe();
        }
    }

    static class RaceProbe {
        final List<BroadcastStartedEvent> started = new CopyOnWriteArrayList<>();
        final List<BroadcastInterruptedEvent> interrupted = new CopyOnWriteArrayList<>();
        final List<BroadcastDeletedEvent> deleted = new CopyOnWriteArrayList<>();
        final List<BroadcastResumedEvent> resumed = new CopyOnWriteArrayList<>();
        final List<BroadcastEndedEvent> ended = new CopyOnWriteArrayList<>();
        final AtomicReference<Runnable> beforeCommit = new AtomicReference<>();
        final AtomicInteger beforeCommitRuns = new AtomicInteger();
        final AtomicReference<Long> versionSeenByCompetitor = new AtomicReference<>();

        void clear() {
            started.clear();
            interrupted.clear();
            deleted.clear();
            resumed.clear();
            ended.clear();
            beforeCommit.set(null);
            beforeCommitRuns.set(0);
            versionSeenByCompetitor.set(null);
        }

        /** 테스트 전용: 첫 전이의 commit 직전에 한 번만 경쟁 트랜잭션을 커밋시킨다. 업무 처리를 하는 소비자가 아니다. */
        @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
        public void beforeStartedCommit(BroadcastStartedEvent event) {
            runCompetitorOnce();
        }

        @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
        public void beforeInterruptedCommit(BroadcastInterruptedEvent event) {
            runCompetitorOnce();
        }

        @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
        public void beforeResumedCommit(BroadcastResumedEvent event) {
            runCompetitorOnce();
        }

        @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
        public void beforeEndedCommit(BroadcastEndedEvent event) {
            runCompetitorOnce();
        }

        @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
        public void onResumed(BroadcastResumedEvent event) {
            resumed.add(event);
        }

        @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
        public void onEnded(BroadcastEndedEvent event) {
            ended.add(event);
        }

        private void runCompetitorOnce() {
            Runnable competitor = beforeCommit.getAndSet(null);
            if (competitor != null) {
                beforeCommitRuns.incrementAndGet();
                competitor.run();
            }
        }

        @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
        public void onStarted(BroadcastStartedEvent event) {
            started.add(event);
        }

        @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
        public void onInterrupted(BroadcastInterruptedEvent event) {
            interrupted.add(event);
        }

        @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
        public void onDeleted(BroadcastDeletedEvent event) {
            deleted.add(event);
        }
    }
}
