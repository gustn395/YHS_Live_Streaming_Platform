package com.yhs.livestreaming.broadcast;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.broadcast.app.BroadcastReconciliationService;
import com.yhs.livestreaming.broadcast.app.ReconciliationRun;
import com.yhs.livestreaming.broadcast.app.api.ActiveStreamLookup;
import com.yhs.livestreaming.broadcast.app.api.ActiveStreamStatus;
import com.yhs.livestreaming.broadcast.app.api.BroadcastInterruptedEvent;
import com.yhs.livestreaming.broadcast.app.api.BroadcastTransitionApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastTransitionResult;
import com.yhs.livestreaming.broadcast.in.BroadcastAutoEndScheduler;
import com.yhs.livestreaming.broadcast.in.BroadcastReconciliationRunner;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiFunction;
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
import org.springframework.scheduling.TaskScheduler;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import testsupport.AppIntegrationTest;

/**
 * BC-T025·T069: 포트 구현체(테스트 대역)가 있는 환경에서 실제 Bean·트랜잭션(PostgreSQL)으로 LIVE 대사를 검증한다(BC-D063·BC-D064).
 * 이 클래스는 자동 실행을 켜고 기동하므로, 공용 스케줄러 자동 구성 유지와 기동 뒤 전용 실행기 시작도 확인한다. 각 테스트는 자기
 * 대사 실행({@link ReconciliationRun})을 만들어 직접 한 단계씩 돌린다. 테스트 자동 롤백을 쓰지 않는다.
 */
@SpringBootTest(properties = {"broadcast.auto-end.enabled=true", "broadcast.reconciliation.enabled=true"})
@AppIntegrationTest
@Import(BroadcastReconciliationIntegrationTest.PortConfiguration.class)
class BroadcastReconciliationIntegrationTest {

    @Autowired
    private BroadcastReconciliationService reconciliation;
    @Autowired
    private BroadcastTransitionApi transitions;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private FakePort port;
    @Autowired
    private InterruptedProbe probe;
    @Autowired
    private ApplicationContext context;

    private long owner;
    private long id;

    @BeforeEach
    void setUp() {
        port.reset();
        probe.interrupted.clear();
        owner = jdbc.queryForObject("INSERT INTO members (username, password_hash, email, email_verified, nickname, role, "
                + "account_type, account_status, created_at, updated_at) VALUES ('owner01', 'x', 'owner@example.com', "
                + "true, '방송자', 'USER', 'LOCAL', 'ACTIVE', now(), now()) RETURNING id", Long.class);
        id = jdbc.queryForObject("INSERT INTO broadcasts (owner_id, title, stream_path_id, status, version, created_at, "
                + "updated_at) VALUES (?, '원본', ?, 'READY', 0, now(), now()) RETURNING id", Long.class,
                owner, UUID.randomUUID().toString().replace("-", ""));
    }

    @AfterEach
    void cleanUp() {
        port.reset();
        jdbc.update("DELETE FROM broadcast_stream_sessions");
        jdbc.update("DELETE FROM broadcasts");
        jdbc.update("DELETE FROM members");
    }

    private UUID live() {
        UUID session = UUID.randomUUID();
        assertThat(transitions.confirmPublish(id, owner, session)).isEqualTo(BroadcastTransitionResult.CHANGED);
        return session;
    }

    private Map<String, Object> row() {
        return jdbc.queryForMap("SELECT * FROM broadcasts WHERE id = ?", id);
    }

    @Test
    void inactiveSessionIsInterruptedOnceAfterLookupOutsideTransaction() {
        UUID session = live();
        port.answer = (broadcastId, asked) -> ActiveStreamStatus.INACTIVE;
        ReconciliationRun run = reconciliation.start().orElseThrow();
        Instant before = Instant.now();

        run.step();
        Instant after = Instant.now();

        Map<String, Object> row = row();
        assertThat(row.get("status")).isEqualTo("INTERRUPTED");
        Instant interruptedAt = ((Timestamp) row.get("interrupted_at")).toInstant();
        assertThat(interruptedAt).isBetween(before.minusMillis(1), after); // 중단 시각 = 단계 안의 확인 시각
        assertThat(Duration.between(interruptedAt, ((Timestamp) row.get("reconnect_deadline_at")).toInstant()))
                .isEqualTo(Duration.ofSeconds(180));
        assertThat(probe.interrupted).singleElement().satisfies(event -> {
            assertThat(event.broadcastId()).isEqualTo(id);
            assertThat(event.streamSessionId()).isEqualTo(session);
        });
        assertThat(port.asked).containsExactly(session);
        assertThat(port.transactionActiveDuringLookup).containsOnly(false); // 쓰기 트랜잭션 밖에서 조회
        assertThat(run.isFinished()).isTrue();
    }

    @Test
    void reconnectBetweenLookupAndTransitionKeepsNewSessionLive() {
        UUID first = live();
        UUID second = UUID.randomUUID();
        port.answer = (broadcastId, asked) -> {
            // 조회 중에 이전 세션이 끊기고 새 세션으로 재연결됨(트랜잭션 밖이라 공개 명령을 그대로 부를 수 있다)
            assertThat(transitions.interrupt(id, first)).isEqualTo(BroadcastTransitionResult.CHANGED);
            assertThat(transitions.confirmPublish(id, owner, second)).isEqualTo(BroadcastTransitionResult.CHANGED);
            return ActiveStreamStatus.INACTIVE;
        };
        ReconciliationRun run = reconciliation.start().orElseThrow();

        run.step();

        assertThat(row().get("status")).isEqualTo("LIVE");
        assertThat(row().get("active_stream_session_id")).isEqualTo(second);
        assertThat(probe.interrupted).singleElement().extracting(BroadcastInterruptedEvent::streamSessionId)
                .isEqualTo(first); // 조회 중 Hook의 중단 1건뿐, 대사가 새 세션을 중단하지 않음
        assertThat(run.isFinished()).isTrue();
    }

    @Test
    void activeAndUnavailableKeepLiveState() {
        live();
        Map<String, Object> before = row();
        port.answer = (broadcastId, asked) -> ActiveStreamStatus.UNAVAILABLE;
        ReconciliationRun unavailable = reconciliation.start().orElseThrow();

        unavailable.step();

        assertThat(row()).isEqualTo(before);
        assertThat(unavailable.isFinished()).isFalse(); // 백오프 뒤 재처리 대상

        port.answer = (broadcastId, asked) -> ActiveStreamStatus.ACTIVE;
        ReconciliationRun active = reconciliation.start().orElseThrow();
        active.step();

        assertThat(row()).isEqualTo(before);
        assertThat(active.isFinished()).isTrue();
        assertThat(probe.interrupted).isEmpty();
    }

    @Test
    void sharedSchedulerStaysAutoConfiguredAndReconciliationRunsOnItsOwnThread() { // BC-T069
        assertThat(context.getBeansOfType(BroadcastAutoEndScheduler.class)).hasSize(1);
        assertThat(context.getBeansOfType(BroadcastReconciliationRunner.class)).hasSize(1);
        assertThat(context.getBeansOfType(TaskScheduler.class)).containsOnlyKeys("taskScheduler");
        // 기동 완료 뒤 전용 실행기가 시작됐다(기동 시 LIVE가 없어 실행은 첫 단계에서 끝나고, 실행기 스레드는 앱 종료 때 정리된다)
        assertThat(Thread.getAllStackTraces().keySet()).anySatisfy(thread ->
                assertThat(thread.getName()).startsWith("broadcast-reconcile-"));
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class PortConfiguration {
        @Bean
        FakePort fakePort() {
            return new FakePort();
        }

        @Bean
        InterruptedProbe interruptedProbe() {
            return new InterruptedProbe();
        }
    }

    /** 대사 포트 대역. 질문받은 세션, 조회 시점의 트랜잭션 여부를 기록한다. */
    static class FakePort implements ActiveStreamLookup {
        volatile BiFunction<Long, UUID, ActiveStreamStatus> answer;
        final List<UUID> asked = new CopyOnWriteArrayList<>();
        final List<Boolean> transactionActiveDuringLookup = new CopyOnWriteArrayList<>();

        void reset() {
            answer = (broadcastId, session) -> ActiveStreamStatus.ACTIVE;
            asked.clear();
            transactionActiveDuringLookup.clear();
        }

        @Override
        public ActiveStreamStatus findActiveStream(long broadcastId, UUID streamSessionId) {
            asked.add(streamSessionId);
            transactionActiveDuringLookup.add(TransactionSynchronizationManager.isActualTransactionActive());
            BiFunction<Long, UUID, ActiveStreamStatus> current = answer;
            return current == null ? ActiveStreamStatus.ACTIVE : current.apply(broadcastId, streamSessionId);
        }
    }

    static class InterruptedProbe {
        final List<BroadcastInterruptedEvent> interrupted = new CopyOnWriteArrayList<>();

        @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
        public void onInterrupted(BroadcastInterruptedEvent event) {
            interrupted.add(event);
        }
    }
}
