package com.yhs.livestreaming.broadcast.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.broadcast.domain.Broadcast;
import com.yhs.livestreaming.broadcast.domain.BroadcastStatus;
import com.yhs.livestreaming.broadcast.domain.TransitionOutcome;
import com.yhs.livestreaming.global.persistence.GlobalJpaConfig;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.hibernate.StaleObjectStateException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * BC-T038: 저장·재조회 왕복, 시간 정밀도, 낙관적 잠금(BC-D021). BC-T004·BC-T005 영속성: 논리 삭제 제외 조회, 내 방송 페이지 정렬(BC-D025). 각 save가 자기 트랜잭션에서 커밋되도록 테스트 트랜잭션을 끈다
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

    /** 논리 삭제 Fixture(BC-D014): 도메인 삭제 메서드는 BC-W03에서 생기므로 SQL로 READY 방송에 deleted_at을 기록한다. */
    private void markDeleted(Long id) {
        jdbc.update("UPDATE broadcasts SET deleted_at = now() WHERE id = ?", id);
    }

    @Test
    void findActiveByIdExcludesLogicallyDeleted() { // BC-T004
        Long active = repository.save(newBroadcast("e".repeat(32))).getId();
        Long deleted = repository.save(newBroadcast("f".repeat(32))).getId();
        markDeleted(deleted);

        assertThat(repository.findActiveById(active)).isPresent();
        assertThat(repository.findActiveById(deleted)).isEmpty();
        assertThat(repository.findActiveById(Long.MAX_VALUE)).isEmpty();
    }

    @Test
    void findActiveByOwnerReturnsOwnPagesNewestFirstWithIdTieBreak() { // BC-T005
        Long b1 = repository.save(Broadcast.create(7L, "1", null, "1".repeat(32))).getId();
        Long b2 = repository.save(Broadcast.create(7L, "2", null, "2".repeat(32))).getId();
        Long b3 = repository.save(Broadcast.create(7L, "3", null, "3".repeat(32))).getId();
        Long b4 = repository.save(Broadcast.create(7L, "4", null, "4".repeat(32))).getId();
        Long deleted = repository.save(Broadcast.create(7L, "삭제", null, "5".repeat(32))).getId();
        repository.save(Broadcast.create(8L, "타인", null, "6".repeat(32)));
        markDeleted(deleted);
        // b2·b3는 같은 createdAt(id 내림차순으로 안정 정렬), b4는 가장 오래됨, b1은 가장 최근
        jdbc.update("UPDATE broadcasts SET created_at = TIMESTAMPTZ '2026-12-02 03:00:00+00' WHERE id IN (?, ?)", b2, b3);
        jdbc.update("UPDATE broadcasts SET created_at = TIMESTAMPTZ '2026-12-02 02:00:00+00' WHERE id = ?", b4);
        jdbc.update("UPDATE broadcasts SET created_at = TIMESTAMPTZ '2026-12-02 04:00:00+00' WHERE id IN (?, ?)", b1,
                deleted);

        Page<Broadcast> first = repository.findActiveByOwner(7L, 0, 3);
        Page<Broadcast> last = repository.findActiveByOwner(7L, 1, 3);
        Page<Broadcast> beyond = repository.findActiveByOwner(7L, 2, 3);

        assertThat(ids(first)).containsExactly(b1, Math.max(b2, b3), Math.min(b2, b3));
        assertThat(ids(last)).containsExactly(b4);
        assertThat(beyond.getContent()).isEmpty();
        assertThat(first.getTotalElements()).isEqualTo(4);
        assertThat(first.getTotalPages()).isEqualTo(2);
        assertThat(repository.findActiveByOwner(9L, 0, 20).getTotalElements()).isZero();
    }

    private static List<Long> ids(Page<Broadcast> page) {
        return page.getContent().stream().map(Broadcast::getId).toList();
    }
}
