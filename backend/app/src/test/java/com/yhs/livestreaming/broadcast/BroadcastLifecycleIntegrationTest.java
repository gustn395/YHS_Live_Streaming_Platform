package com.yhs.livestreaming.broadcast;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.broadcast.app.api.ActiveStreamLookup;
import com.yhs.livestreaming.broadcast.app.api.ActiveStreamStatus;
import com.yhs.livestreaming.broadcast.app.api.BroadcastEndedEvent;
import com.yhs.livestreaming.broadcast.app.api.BroadcastInterruptedEvent;
import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastResumedEvent;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStartedEvent;
import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.broadcast.app.api.BroadcastTransitionApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastTransitionResult;
import com.yhs.livestreaming.broadcast.app.api.PublishAllowance;
import com.yhs.livestreaming.streaming.app.StreamActivityLookup;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;
import testsupport.AppIntegrationTest;

/**
 * BC-T014·T015·T016·T022(BC-W08 담당분)·T026·T060·T061·T064·T065, BC-W09의 BC-T014(Resumed·Ended)·T018·T020·T021·T022·T026·T066: 실제 Spring Bean·실제 트랜잭션(PostgreSQL)으로 공개 계약을
 * 검증한다. 테스트 자동 롤백을 쓰지 않는다.
 */
@SpringBootTest
@AppIntegrationTest
@Import(BroadcastLifecycleIntegrationTest.ProbeConfiguration.class)
class BroadcastLifecycleIntegrationTest {

    @Autowired
    private BroadcastTransitionApi transitions;
    @Autowired
    private BroadcastQueryApi queries;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private LifecycleProbe probe;
    @Autowired
    private ApplicationContext context;

    private long owner;
    private long other;
    private long id;

    @BeforeEach
    void setUp() {
        probe.clear();
        owner = insertMember("owner01", "ACTIVE");
        other = insertMember("other01", "ACTIVE");
        id = jdbc.queryForObject("INSERT INTO broadcasts (owner_id, title, stream_path_id, status, version, created_at, "
                + "updated_at) VALUES (?, '원본', ?, 'READY', 0, now(), now()) RETURNING id", Long.class,
                owner, UUID.randomUUID().toString().replace("-", ""));
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM broadcast_stream_sessions");
        jdbc.update("DELETE FROM broadcasts");
        jdbc.update("DELETE FROM members");
        probe.clear();
    }

    @Test
    void confirmPublishIsCommittedAndConsumedOnceBeforeItReturns() {
        UUID session = UUID.randomUUID();

        assertThat(transitions.confirmPublish(id, owner, session)).isEqualTo(BroadcastTransitionResult.CHANGED);

        Map<String, Object> row = row();
        assertThat(row.get("status")).isEqualTo("LIVE");
        assertThat(row.get("active_stream_session_id")).isEqualTo(session);
        assertThat(row.get("version")).isEqualTo(1L);
        assertThat(probe.started).singleElement().satisfies(event -> {
            assertThat(event.broadcastId()).isEqualTo(id);
            assertThat(event.ownerId()).isEqualTo(owner);
            assertThat(event.streamSessionId()).isEqualTo(session);
            assertThat(event.occurredAt()).isEqualTo(((Timestamp) row.get("started_at")).toInstant());
        });

        // BC-T026: 같은 요청 반복은 상태·version·이벤트 변화 없음.
        assertThat(transitions.confirmPublish(id, owner, session)).isEqualTo(BroadcastTransitionResult.ALREADY_APPLIED);
        assertThat(row()).isEqualTo(row);
        assertThat(probe.started).hasSize(1);
    }

    @Test
    void interruptIsCommittedWithDeadlineAndStaleHooksAreIgnored() {
        UUID session = UUID.randomUUID();
        makeLive(session);

        assertThat(transitions.interrupt(id, session)).isEqualTo(BroadcastTransitionResult.CHANGED);

        Map<String, Object> row = row();
        assertThat(row.get("status")).isEqualTo("INTERRUPTED");
        assertThat(row.get("version")).isEqualTo(1L);
        assertThat(Duration.between(((Timestamp) row.get("interrupted_at")).toInstant(),
                ((Timestamp) row.get("reconnect_deadline_at")).toInstant())).isEqualTo(Duration.ofSeconds(180));
        assertThat(probe.interrupted).singleElement().satisfies(event -> {
            assertThat(event.streamSessionId()).isEqualTo(session);
            assertThat(event.occurredAt()).isEqualTo(((Timestamp) row.get("interrupted_at")).toInstant());
        });

        assertThat(transitions.interrupt(id, session)).isEqualTo(BroadcastTransitionResult.ALREADY_APPLIED);
        assertThat(transitions.interrupt(id, UUID.randomUUID())).isEqualTo(BroadcastTransitionResult.STALE_IGNORED);
        assertThat(row()).isEqualTo(row);
        assertThat(probe.interrupted).hasSize(1);
    }

    @Test
    void noChangeResultsLeaveRowAndVersionUntouchedAndPublishNothing() {
        UUID session = UUID.randomUUID();
        Map<String, Object> ready = row();
        assertResultKeepsRow(() -> transitions.interrupt(id, session), BroadcastTransitionResult.REJECTED, ready);
        assertResultKeepsRow(() -> transitions.confirmPublish(id, other, session), BroadcastTransitionResult.NOT_OWNER,
                ready);
        jdbc.update("UPDATE members SET account_status = 'DISABLED' WHERE id = ?", owner);
        assertResultKeepsRow(() -> transitions.confirmPublish(id, owner, session),
                BroadcastTransitionResult.MEMBER_INACTIVE, ready);
        jdbc.update("UPDATE members SET account_status = 'ACTIVE' WHERE id = ?", owner);

        makeLive(session);
        Map<String, Object> live = row();
        assertResultKeepsRow(() -> transitions.confirmPublish(id, owner, UUID.randomUUID()),
                BroadcastTransitionResult.REJECTED, live); // BC-T022: LIVE 중 다른 세션의 확인

        jdbc.update("UPDATE broadcasts SET status = 'ENDED', ended_at = now(), deleted_at = now() WHERE id = ?", id);
        Map<String, Object> deleted = row();
        assertResultKeepsRow(() -> transitions.confirmPublish(id, owner, session), BroadcastTransitionResult.NOT_FOUND,
                deleted);
        assertResultKeepsRow(() -> transitions.interrupt(id, session), BroadcastTransitionResult.NOT_FOUND, deleted);

        assertThat(probe.started).isEmpty();
        assertThat(probe.interrupted).isEmpty();
    }

    @Test
    void commandsInsideCallerTransactionViolateContractAndChangeNothing() {
        Map<String, Object> before = row();
        UUID session = UUID.randomUUID();
        TransactionTemplate caller = new TransactionTemplate(transactionManager);

        caller.executeWithoutResult(tx -> {
            assertThatThrownBy(() -> transitions.confirmPublish(id, owner, session))
                    .isInstanceOf(IllegalTransactionStateException.class);
            assertThatThrownBy(() -> transitions.interrupt(id, session))
                    .isInstanceOf(IllegalTransactionStateException.class);
            assertThatThrownBy(() -> transitions.end(id, owner))
                    .isInstanceOf(IllegalTransactionStateException.class);
        });

        assertThat(row()).isEqualTo(before);
        assertThat(probe.started).isEmpty();
        assertThat(probe.interrupted).isEmpty();
    }

    @Test
    void queriesWorkInsideAndOutsideCallerTransaction() {
        assertThat(queries.findStatus(id)).get().satisfies(view -> {
            assertThat(view.broadcastId()).isEqualTo(id);
            assertThat(view.ownerId()).isEqualTo(owner);
            assertThat(view.status()).isEqualTo(BroadcastState.READY);
            assertThat(view.reconnectDeadlineAt()).isNull();
        });
        assertThat(queries.checkPublishAllowance(id, owner)).isEqualTo(PublishAllowance.ALLOWED);

        new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
            assertThat(queries.findStatus(id)).isPresent();
            assertThat(queries.checkPublishAllowance(id, other)).isEqualTo(PublishAllowance.NOT_OWNER);
        });

        jdbc.update("UPDATE broadcasts SET deleted_at = now() WHERE id = ?", id);
        assertThat(queries.findStatus(id)).isEmpty();
        assertThat(queries.checkPublishAllowance(id, owner)).isEqualTo(PublishAllowance.NOT_FOUND);
    }

    @Test
    void statusByStreamPathIdMatchesIdLookupAndExcludesDeleted() { // BC-T064·BC-T077 (BC-D073)
        String pathId = (String) row().get("stream_path_id");

        assertThat(queries.findStatusByStreamPathId(pathId)).isEqualTo(queries.findStatus(id))
                .get().satisfies(view -> assertThat(view.streamPathId()).isEqualTo(pathId));
        new TransactionTemplate(transactionManager).executeWithoutResult(
                tx -> assertThat(queries.findStatusByStreamPathId(pathId)).isPresent());
        assertThat(queries.findStatusByStreamPathId(pathId.toUpperCase())).isEmpty();

        jdbc.update("UPDATE broadcasts SET deleted_at = now() WHERE id = ?", id);
        assertThat(queries.findStatusByStreamPathId(pathId)).isEmpty();
    }

    @Test
    void interruptedStatusExposesStoredDeadline() {
        UUID session = UUID.randomUUID();
        makeLive(session);
        transitions.interrupt(id, session);

        assertThat(queries.findStatus(id)).get().satisfies(view -> {
            assertThat(view.status()).isEqualTo(BroadcastState.INTERRUPTED);
            assertThat(view.reconnectDeadlineAt())
                    .isEqualTo(((Timestamp) row().get("reconnect_deadline_at")).toInstant());
        });
        assertThat(queries.checkPublishAllowance(id, owner)).isEqualTo(PublishAllowance.ALLOWED);
    }

    @Test
    void contextHasExactlyOneStreamingActiveStreamLookup() throws NoSuchMethodException {
        // ST-D017(ST-W08): Streaming 구현체가 조건 없이 하나 등록된다. MediaMTX 연결은 기동 조건이 아니다(기동 중 호출 없음).
        assertThat(context.getBeansOfType(ActiveStreamLookup.class).values())
                .singleElement().isInstanceOf(StreamActivityLookup.class);
        // BC-T065(BC-W10 변경): 포트는 방송 ID와 송출 세션 ID로 그 세션의 활성 여부를 묻는다(BC-D063).
        assertThat(ActiveStreamLookup.class.getMethod("findActiveStream", long.class, UUID.class).getReturnType())
                .isEqualTo(ActiveStreamStatus.class);
        assertThat(ActiveStreamLookup.class.getMethods()).hasSize(1);
    }

    // ---- BC-W09 재연결 (BC-D054 (1)·BC-D059·BC-D061) ----

    @Test
    void reconnectWithUnusedSessionIsCommittedRecordedAndConsumedOnce() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        transitions.confirmPublish(id, owner, first);
        transitions.interrupt(id, first);
        Map<String, Object> interrupted = row();

        assertThat(transitions.confirmPublish(id, owner, second)).isEqualTo(BroadcastTransitionResult.CHANGED);

        Map<String, Object> row = row();
        assertThat(row.get("status")).isEqualTo("LIVE");
        assertThat(row.get("active_stream_session_id")).isEqualTo(second);
        assertThat(row.get("reconnect_deadline_at")).isNull();
        assertThat(row.get("interrupted_at")).isEqualTo(interrupted.get("interrupted_at"));
        assertThat(row.get("version")).isEqualTo(3L); // 시작·중단·재연결 각 1회
        assertThat(usedSessions()).containsExactlyInAnyOrder(first, second);
        assertThat(probe.resumed).singleElement().satisfies(event -> {
            assertThat(event.broadcastId()).isEqualTo(id);
            assertThat(event.ownerId()).isEqualTo(owner);
            assertThat(event.streamSessionId()).isEqualTo(second);
            assertThat(event.occurredAt()).isAfterOrEqualTo(((Timestamp) row.get("interrupted_at")).toInstant())
                    .isBefore(((Timestamp) interrupted.get("reconnect_deadline_at")).toInstant());
        });

        // BC-T026: 같은 요청 반복은 변화 없음, 이력 추가 없음
        assertThat(transitions.confirmPublish(id, owner, second)).isEqualTo(BroadcastTransitionResult.ALREADY_APPLIED);
        assertThat(row()).isEqualTo(row);
        assertThat(usedSessions()).hasSize(2);
        assertThat(probe.resumed).hasSize(1);
    }

    @Test
    void reconnectWithCurrentOrPreviouslyUsedSessionIsRejectedWithoutHistory() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        transitions.confirmPublish(id, owner, first);
        transitions.interrupt(id, first);
        transitions.confirmPublish(id, owner, second);
        transitions.interrupt(id, second);
        Map<String, Object> before = row();
        probe.clear();

        assertResultKeepsRow(() -> transitions.confirmPublish(id, owner, first), BroadcastTransitionResult.REJECTED,
                before); // A→B→A 재사용(BC-T018)
        assertResultKeepsRow(() -> transitions.confirmPublish(id, owner, second), BroadcastTransitionResult.REJECTED,
                before); // 중단된 현재 세션
        assertThat(usedSessions()).containsExactlyInAnyOrder(first, second);
        assertThat(probe.resumed).isEmpty();
    }

    @Test
    void orderReversalIsRecoveredByReconfirmAfterInterrupt() { // BC-T022 BC-W09 몫
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        transitions.confirmPublish(id, owner, a);

        assertThat(transitions.confirmPublish(id, owner, b)).isEqualTo(BroadcastTransitionResult.REJECTED);
        assertThat(transitions.interrupt(id, a)).isEqualTo(BroadcastTransitionResult.CHANGED);
        assertThat(transitions.confirmPublish(id, owner, b)).isEqualTo(BroadcastTransitionResult.CHANGED);

        assertThat(row().get("active_stream_session_id")).isEqualTo(b);
        assertThat(transitions.interrupt(id, a)).isEqualTo(BroadcastTransitionResult.STALE_IGNORED); // 늦은 A Hook
        assertThat(probe.resumed).singleElement().extracting(BroadcastResumedEvent::streamSessionId).isEqualTo(b);
    }

    // ---- BC-W09 명시적 종료 (BC-D060·BC-D061) ----

    @Test
    void endIsCommittedFirstAndLaterSignalsChangeNothing() {
        UUID session = UUID.randomUUID();
        transitions.confirmPublish(id, owner, session);
        Map<String, Object> live = row();
        assertResultKeepsRow(() -> transitions.end(id, other), BroadcastTransitionResult.NOT_OWNER, live);

        assertThat(transitions.end(id, owner)).isEqualTo(BroadcastTransitionResult.CHANGED);

        Map<String, Object> ended = row();
        assertThat(ended.get("status")).isEqualTo("ENDED");
        assertThat(ended.get("version")).isEqualTo(2L);
        assertThat(probe.ended).singleElement().satisfies(event -> {
            assertThat(event.broadcastId()).isEqualTo(id);
            assertThat(event.ownerId()).isEqualTo(owner);
            assertThat(event.streamSessionId()).isEqualTo(session);
            assertThat(event.occurredAt()).isEqualTo(((Timestamp) ended.get("ended_at")).toInstant());
        });

        // BC-T021: 중복 종료·종료 뒤 Hook·재시작은 변화 없음
        assertResultKeepsRow(() -> transitions.end(id, owner), BroadcastTransitionResult.ALREADY_APPLIED, ended);
        assertResultKeepsRow(() -> transitions.interrupt(id, session), BroadcastTransitionResult.STALE_IGNORED, ended);
        assertResultKeepsRow(() -> transitions.confirmPublish(id, owner, UUID.randomUUID()),
                BroadcastTransitionResult.REJECTED, ended);
        assertThat(probe.ended).hasSize(1);
        assertThat(usedSessions()).containsExactly(session);
    }

    @Test
    void endFromInterruptedDoesNotCheckMemberStatus() {
        UUID session = UUID.randomUUID();
        transitions.confirmPublish(id, owner, session);
        transitions.interrupt(id, session);
        jdbc.update("UPDATE members SET account_status = 'DISABLED' WHERE id = ?", owner);

        assertThat(transitions.end(id, owner)).isEqualTo(BroadcastTransitionResult.CHANGED);

        assertThat(row().get("status")).isEqualTo("ENDED");
        assertThat(probe.ended).hasSize(1);
    }

    @Test
    void endOnReadyOrDeletedChangesNothing() {
        Map<String, Object> ready = row();
        assertResultKeepsRow(() -> transitions.end(id, owner), BroadcastTransitionResult.REJECTED, ready);

        jdbc.update("UPDATE broadcasts SET deleted_at = now() WHERE id = ?", id);
        Map<String, Object> deleted = row();
        assertResultKeepsRow(() -> transitions.end(id, owner), BroadcastTransitionResult.NOT_FOUND, deleted);
        assertThat(probe.ended).isEmpty();
    }

    private List<UUID> usedSessions() {
        return jdbc.queryForList("SELECT stream_session_id FROM broadcast_stream_sessions WHERE broadcast_id = ?",
                UUID.class, id);
    }

    private void assertResultKeepsRow(Supplier<BroadcastTransitionResult> call, BroadcastTransitionResult expected,
                                      Map<String, Object> before) {
        assertThat(call.get()).isEqualTo(expected);
        assertThat(row()).isEqualTo(before);
    }

    private void makeLive(UUID session) {
        jdbc.update("UPDATE broadcasts SET status = 'LIVE', active_stream_session_id = ?, "
                + "started_at = now() - interval '1 minute' WHERE id = ?", session, id);
    }

    private long insertMember(String username, String status) {
        return jdbc.queryForObject("INSERT INTO members (username, password_hash, email, email_verified, nickname, role, "
                + "account_type, account_status, created_at, updated_at) VALUES (?, 'x', ?, true, ?, 'USER', 'LOCAL', ?, "
                + "now(), now()) RETURNING id", Long.class, username, username + "@example.com", username, status);
    }

    private Map<String, Object> row() {
        return jdbc.queryForMap("SELECT * FROM broadcasts WHERE id = ?", id);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ProbeConfiguration {
        @Bean
        LifecycleProbe lifecycleProbe() {
            return new LifecycleProbe();
        }
    }

    static class LifecycleProbe {
        final List<BroadcastStartedEvent> started = new CopyOnWriteArrayList<>();
        final List<BroadcastInterruptedEvent> interrupted = new CopyOnWriteArrayList<>();
        final List<BroadcastResumedEvent> resumed = new CopyOnWriteArrayList<>();
        final List<BroadcastEndedEvent> ended = new CopyOnWriteArrayList<>();

        void clear() {
            started.clear();
            interrupted.clear();
            resumed.clear();
            ended.clear();
        }

        @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
        public void onResumed(BroadcastResumedEvent event) {
            resumed.add(event);
        }

        @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
        public void onEnded(BroadcastEndedEvent event) {
            ended.add(event);
        }

        @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
        public void onStarted(BroadcastStartedEvent event) {
            started.add(event);
        }

        @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
        public void onInterrupted(BroadcastInterruptedEvent event) {
            interrupted.add(event);
        }
    }
}
