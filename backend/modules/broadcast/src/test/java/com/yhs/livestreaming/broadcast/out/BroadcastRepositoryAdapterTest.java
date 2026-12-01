package com.yhs.livestreaming.broadcast.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.broadcast.domain.Broadcast;
import com.yhs.livestreaming.broadcast.domain.BroadcastStatus;
import com.yhs.livestreaming.broadcast.domain.TransitionOutcome;
import com.yhs.livestreaming.global.persistence.GlobalJpaConfig;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.hibernate.StaleObjectStateException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * BC-T038: 저장·재조회 왕복, 시간 정밀도, 낙관적 잠금(BC-D021). 각 save가 자기 트랜잭션에서 커밋되도록 테스트 트랜잭션을 끈다
 * (같은 영속성 컨텍스트에 남으면 낡은 사본을 만들 수 없다). Hibernate는 ddl-auto=validate라 엔티티와 DDL이 다르면 컨텍스트가 뜨지 않는다.
 */
@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({BroadcastRepositoryAdapter.class, GlobalJpaConfig.class})
@Testcontainers
class BroadcastRepositoryAdapterTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private static final Instant T0 = Instant.parse("2026-12-01T05:00:00.123456789Z");
    private static final UUID SESSION_A = UUID.fromString("00000000-0000-4000-8000-00000000000a");
    private static final UUID SESSION_B = UUID.fromString("00000000-0000-4000-8000-00000000000b");

    @Autowired
    private BroadcastRepositoryAdapter repository;

    @Autowired
    private JdbcTemplate jdbc;

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM broadcasts");
    }

    private static Broadcast newBroadcast(String pathId) {
        return Broadcast.create(7L, "제목", null, pathId);
    }

    @Test
    void savesReadyAndReloadsAllFields() {
        Broadcast saved = repository.save(newBroadcast("a".repeat(32)));

        Broadcast loaded = repository.findById(saved.getId()).orElseThrow();
        assertThat(loaded.getStatus()).isEqualTo(BroadcastStatus.READY);
        assertThat(loaded.getOwnerId()).isEqualTo(7L);
        assertThat(loaded.getStreamPathId()).isEqualTo("a".repeat(32));
        assertThat(loaded.getVersion()).isZero();
        assertThat(loaded.getCreatedAt()).isNotNull();
        assertThat(loaded.getUpdatedAt()).isNotNull();
    }

    @Test
    void interruptedTimesSurviveRoundTripAndDeadlineBoundaryHoldsAfterReload() {
        Broadcast b = repository.save(newBroadcast("b".repeat(32)));
        b.start(SESSION_A, T0);
        b = repository.save(b);
        b.interrupt(SESSION_A, T0.plusSeconds(10));
        Broadcast saved = repository.save(b);

        Broadcast reloaded = repository.findById(saved.getId()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(BroadcastStatus.INTERRUPTED);
        assertThat(reloaded.getStartedAt()).isEqualTo(T0.truncatedTo(ChronoUnit.MICROS));
        assertThat(reloaded.getInterruptedAt()).isEqualTo(T0.plusSeconds(10).truncatedTo(ChronoUnit.MICROS));
        assertThat(reloaded.getReconnectDeadlineAt()).isEqualTo(reloaded.getInterruptedAt().plus(Broadcast.RECONNECT_GRACE));
        assertThat(reloaded.getActiveStreamSessionId()).isEqualTo(SESSION_A);

        Instant deadline = reloaded.getReconnectDeadlineAt();
        assertThat(reloaded.resume(SESSION_B, deadline)).isEqualTo(TransitionOutcome.REJECTED);
        assertThat(reloaded.resume(SESSION_B, deadline.minus(1, ChronoUnit.MICROS))).isEqualTo(TransitionOutcome.CHANGED);
        Broadcast resumed = repository.save(reloaded);

        Broadcast afterResume = repository.findById(resumed.getId()).orElseThrow();
        assertThat(afterResume.getStatus()).isEqualTo(BroadcastStatus.LIVE);
        assertThat(afterResume.getActiveStreamSessionId()).isEqualTo(SESSION_B);
        assertThat(afterResume.getReconnectDeadlineAt()).isNull();
        assertThat(afterResume.getInterruptedAt()).isEqualTo(T0.plusSeconds(10).truncatedTo(ChronoUnit.MICROS));
    }

    @Test
    void staleCopyFailsWithOptimisticLock() {
        Long id = repository.save(newBroadcast("c".repeat(32))).getId();
        Broadcast first = repository.findById(id).orElseThrow();
        Broadcast stale = repository.findById(id).orElseThrow();

        first.start(SESSION_A, T0);
        assertThat(repository.save(first).getVersion()).isEqualTo(1L);

        stale.start(SESSION_B, T0.plusSeconds(1));
        assertThatThrownBy(() -> repository.save(stale))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class)
                .hasRootCauseInstanceOf(StaleObjectStateException.class);

        Broadcast current = repository.findById(id).orElseThrow();
        assertThat(current.getActiveStreamSessionId()).isEqualTo(SESSION_A);
        assertThat(current.getVersion()).isEqualTo(1L);
    }

    @Test
    void endedStateRoundTrips() {
        Broadcast b = repository.save(newBroadcast("d".repeat(32)));
        b.start(SESSION_A, T0);
        b.end(T0.plusSeconds(30));
        Broadcast saved = repository.save(b);

        Broadcast reloaded = repository.findById(saved.getId()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(BroadcastStatus.ENDED);
        assertThat(reloaded.getEndedAt()).isEqualTo(T0.plusSeconds(30).truncatedTo(ChronoUnit.MICROS));
        assertThat(reloaded.end(T0.plusSeconds(40))).isEqualTo(TransitionOutcome.ALREADY_APPLIED);
    }
}
