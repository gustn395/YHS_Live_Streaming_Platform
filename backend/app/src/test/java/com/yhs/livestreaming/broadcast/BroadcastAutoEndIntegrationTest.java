package com.yhs.livestreaming.broadcast;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.broadcast.app.BroadcastAutoEndService;
import com.yhs.livestreaming.broadcast.app.api.BroadcastEndedEvent;
import com.yhs.livestreaming.broadcast.app.api.BroadcastTransitionApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastTransitionResult;
import com.yhs.livestreaming.broadcast.in.BroadcastAutoEndScheduler;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionOperations;
import testsupport.AppIntegrationTest;

/**
 * BC-T023: 실제 PostgreSQL에서 저장된 마감이 지난 INTERRUPTED의 자동 종료(BC-D062). 종료 시각은 저장된 마감, Ended 이벤트는 커밋 뒤
 * 1회, 마감이 지난 방송은 재연결할 수 없다. 테스트 프로필은 자동 실행을 끄므로({@code broadcast.auto-end.enabled=false}) 서비스를
 * 직접 부른다. 테스트 자동 롤백을 쓰지 않는다.
 */
@SpringBootTest
@AppIntegrationTest
@Import(BroadcastAutoEndIntegrationTest.ProbeConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class BroadcastAutoEndIntegrationTest {

    @Autowired
    private BroadcastAutoEndService autoEnd;
    @Autowired
    private BroadcastTransitionApi transitions;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private EndedProbe probe;
    @Autowired
    private ApplicationContext context;
    @Autowired
    private TransactionOperations transactions;

    private long owner;

    @BeforeEach
    void setUp() {
        probe.ended.clear();
        owner = jdbc.queryForObject("INSERT INTO members (username, password_hash, email, email_verified, nickname, role, "
                + "account_type, account_status, created_at, updated_at) VALUES ('owner01', 'x', 'owner@example.com', "
                + "true, '방송자', 'USER', 'LOCAL', 'ACTIVE', now(), now()) RETURNING id", Long.class);
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM broadcast_stream_sessions");
        jdbc.update("DELETE FROM broadcasts");
        jdbc.update("DELETE FROM members");
        probe.ended.clear();
    }

    /** 불변식을 지키는 SQL Fixture(BC-D014): 시작 ≤ 중단 < 마감. 마감까지 남은 초가 음수면 이미 지난 방송이다. */
    private long interrupted(UUID session, int deadlineInSeconds) {
        return jdbc.queryForObject("INSERT INTO broadcasts (owner_id, title, stream_path_id, status, active_stream_session_id, "
                + "started_at, interrupted_at, reconnect_deadline_at, version, created_at, updated_at) VALUES (?, '중단', ?, "
                + "'INTERRUPTED', ?, now() - interval '1 hour', now() + make_interval(secs => ? - 180), "
                + "now() + make_interval(secs => ?), 0, now(), now()) RETURNING id", Long.class, owner,
                UUID.randomUUID().toString().replace("-", ""), session, deadlineInSeconds, deadlineInSeconds);
    }

    private Map<String, Object> row(long id) {
        return jdbc.queryForMap("SELECT * FROM broadcasts WHERE id = ?", id);
    }

    @Test
    void expiredBroadcastEndsAtStoredDeadlineOnceAndCannotReconnect() {
        UUID session = UUID.randomUUID();
        long id = interrupted(session, -120);
        Instant deadline = ((Timestamp) row(id).get("reconnect_deadline_at")).toInstant();

        autoEnd.runOnce();

        Map<String, Object> ended = row(id);
        assertThat(ended.get("status")).isEqualTo("ENDED");
        assertThat(((Timestamp) ended.get("ended_at")).toInstant()).isEqualTo(deadline);
        assertThat(ended.get("version")).isEqualTo(1L);
        assertThat(((Timestamp) ended.get("updated_at")).toInstant()).isAfter(deadline); // updatedAt은 실제 갱신 시각
        assertThat(probe.ended).singleElement().satisfies(event -> {
            assertThat(event.broadcastId()).isEqualTo(id);
            assertThat(event.streamSessionId()).isEqualTo(session);
            assertThat(event.occurredAt()).isEqualTo(deadline);
        });

        assertThat(transitions.confirmPublish(id, owner, UUID.randomUUID())).isEqualTo(BroadcastTransitionResult.REJECTED);
        autoEnd.runOnce();
        assertThat(row(id)).isEqualTo(ended);
        assertThat(probe.ended).hasSize(1);
    }

    @Test
    void broadcastBeforeDeadlineIsLeftInterrupted() {
        long id = interrupted(UUID.randomUUID(), 120);
        Map<String, Object> before = row(id);

        autoEnd.runOnce();

        assertThat(row(id)).isEqualTo(before);
        assertThat(probe.ended).isEmpty();
    }

    @Test
    void expiryIsRefusedInsideCallerTransactionThroughRealProxy(CapturedOutput output) { // BC-D062: 자기 트랜잭션에서만
        long id = interrupted(UUID.randomUUID(), -120);
        Map<String, Object> before = row(id);

        // 호출자 트랜잭션 안에서 부르면 프록시의 NEVER가 거부한다. 거부가 없으면 종료가 바깥 트랜잭션에 합류해 함께 커밋된다.
        transactions.executeWithoutResult(status -> autoEnd.runOnce());

        assertThat(row(id)).isEqualTo(before);
        assertThat(probe.ended).isEmpty();
        assertThat(output.getAll()).contains("IllegalTransactionStateException");
    }

    @Test
    void testProfileTurnsAutomaticRunOff() {
        assertThat(context.getBeanProvider(BroadcastAutoEndScheduler.class).getIfAvailable()).isNull();
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ProbeConfiguration {
        @Bean
        EndedProbe endedProbe() {
            return new EndedProbe();
        }
    }

    static class EndedProbe {
        final List<BroadcastEndedEvent> ended = new CopyOnWriteArrayList<>();

        @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
        public void onEnded(BroadcastEndedEvent event) {
            ended.add(event);
        }
    }
}
