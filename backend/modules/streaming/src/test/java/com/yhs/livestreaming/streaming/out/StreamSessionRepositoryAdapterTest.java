package com.yhs.livestreaming.streaming.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.global.persistence.GlobalJpaConfig;
import com.yhs.livestreaming.streaming.app.StreamSessionConflictException;
import com.yhs.livestreaming.streaming.domain.StreamSession;
import com.yhs.livestreaming.streaming.domain.StreamSessionStatus;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * 저장소 Adapter: 저장·재조회 왕복(시간 정밀도), 해시로 조회(ST-T003 ST-W07 몫), 유효 세션 조회(ST-D012), 낙관적 잠금. 각 save가 자기
 * 트랜잭션에서 커밋되도록 테스트 트랜잭션을 끈다. ddl-auto=validate라 엔티티와 DDL이 다르면 컨텍스트가 뜨지 않는다.
 */
@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({StreamSessionRepositoryAdapter.class, GlobalJpaConfig.class})
@Testcontainers
class StreamSessionRepositoryAdapterTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private static final Instant T0 = Instant.parse("2026-12-07T05:00:00.123456789Z");
    private static final UUID A = UUID.fromString("00000000-0000-4000-8000-00000000000a");
    private static final UUID B = UUID.fromString("00000000-0000-4000-8000-00000000000b");
    private static final String HASH_A = "a".repeat(64);
    private static final String HASH_B = "b".repeat(64);

    @Autowired
    private StreamSessionRepositoryAdapter repository;

    @Autowired
    private JdbcTemplate jdbc;

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM stream_sessions");
    }

    @Test
    void connectedSessionsAreReadInIdOrderByBatch() { // ST-D040
        UUID connecting = insert(1, "CONNECTING", true, 300);
        UUID active = insert(2, "ACTIVE", true, -300);
        insert(4, "PREPARING", false, 300);
        insert(5, "CLOSED", true, 300);
        insert(6, "FAILED", true, 300);
        UUID stopping = insert(0xff, "STOPPING", true, 300); // Java의 부호 있는 UUID 비교라면 순서가 달라진다

        UUID start = new UUID(0, 0);
        assertThat(repository.findConnectedAfter(start, 2)).extracting(StreamSession::getId)
                .containsExactly(connecting, active);
        assertThat(repository.findConnectedAfter(active, 2)).extracting(StreamSession::getId).containsExactly(stopping);
        assertThat(repository.findConnectedAfter(stopping, 2)).isEmpty();
    }

    @Test
    void expiredPreparingSessionsAreReadInIdOrderByBatch() { // ST-D039 (4)
        UUID first = insert(1, "PREPARING", false, -1);
        insert(2, "PREPARING", false, 1);
        insert(3, "CONNECTING", true, -1);
        insert(4, "FAILED", false, -1);
        UUID boundary = insert(5, "PREPARING", false, 0);

        Instant now = T0.truncatedTo(ChronoUnit.MICROS);
        UUID start = new UUID(0, 0);
        assertThat(repository.findExpiredPreparingAfter(now, start, 10)).extracting(StreamSession::getId)
                .containsExactly(first, boundary);
        assertThat(repository.findExpiredPreparingAfter(now, start, 1)).extracting(StreamSession::getId)
                .containsExactly(first);
        assertThat(repository.findExpiredPreparingAfter(now, first, 1)).extracting(StreamSession::getId)
                .containsExactly(boundary);
    }

    /** 첫 바이트가 {@code order}인 ID로 세션을 넣는다. 방송마다 유효 세션이 하나라 방송 ID도 다르게 한다. */
    private UUID insert(int order, String status, boolean connected, long expiresInSeconds) {
        UUID id = new UUID((long) order << 56 | 0x4000L, 0x8000000000000000L);
        jdbc.update("INSERT INTO stream_sessions (id, broadcast_id, publisher_id, status, connection_id, credential_hash, "
                + "credential_expires_at, started_at, ended_at, version, created_at, updated_at) "
                + "VALUES (?, ?, 20, ?, ?, ?, ?, CASE WHEN ? THEN now() END, CASE WHEN ? THEN now() END, 0, now(), now())", id, 100L + order, status,
                connected ? UUID.randomUUID().toString() : null, String.format("%064x", order),
                java.sql.Timestamp.from(T0.truncatedTo(ChronoUnit.MICROS).plusSeconds(expiresInSeconds)),
                status.equals("ACTIVE") || status.equals("STOPPING"), status.equals("CLOSED") || status.equals("FAILED"));
        return id;
    }

    @Test
    void savesAndReloadsWithMicrosecondPrecision() {
        StreamSession session = StreamSession.prepare(A, 10L, 20L, HASH_A, T0.plusSeconds(300));
        session.markConnecting("mtx-conn-1");
        session.markActive(T0.plusSeconds(1));
        repository.save(session);

        StreamSession found = repository.findById(A).orElseThrow();

        assertThat(found.getBroadcastId()).isEqualTo(10L);
        assertThat(found.getPublisherId()).isEqualTo(20L);
        assertThat(found.getStatus()).isEqualTo(StreamSessionStatus.ACTIVE);
        assertThat(found.getConnectionId()).isEqualTo("mtx-conn-1");
        assertThat(found.getCredentialHash()).isEqualTo(HASH_A);
        assertThat(found.getCredentialExpiresAt()).isEqualTo(T0.plusSeconds(300).truncatedTo(ChronoUnit.MICROS));
        assertThat(found.getStartedAt()).isEqualTo(T0.plusSeconds(1).truncatedTo(ChronoUnit.MICROS));
        assertThat(found.getCreatedAt()).isNotNull();
        assertThat(found.getVersion()).isZero();
    }

    @Test
    void findsSessionByCredentialHash() {
        repository.save(StreamSession.prepare(A, 10L, 20L, HASH_A, T0.plusSeconds(300)));
        repository.save(StreamSession.prepare(B, 11L, 20L, HASH_B, T0.plusSeconds(300)));

        assertThat(repository.findByCredentialHash(HASH_B)).map(StreamSession::getId).contains(B);
        assertThat(repository.findByCredentialHash("c".repeat(64))).isEmpty();
    }

    @Test
    void findsOnlyTheValidSessionOfABroadcast() {
        StreamSession ended = StreamSession.prepare(A, 10L, 20L, HASH_A, T0.plusSeconds(300));
        ended.close(T0.plusSeconds(1));
        repository.save(ended);

        assertThat(repository.findValidByBroadcastId(10L)).isEmpty();

        repository.save(StreamSession.prepare(B, 10L, 20L, HASH_B, T0.plusSeconds(300)));

        assertThat(repository.findValidByBroadcastId(10L)).map(StreamSession::getId).contains(B);
        assertThat(repository.findValidByBroadcastId(99L)).isEmpty();
    }

    @Test
    void staleCopyFailsWithOptimisticLock() {
        repository.save(StreamSession.prepare(A, 10L, 20L, HASH_A, T0.plusSeconds(300)));
        StreamSession first = repository.findById(A).orElseThrow();
        StreamSession stale = repository.findById(A).orElseThrow();

        first.markConnecting("mtx-conn-1");
        repository.save(first);
        stale.close(T0.plusSeconds(1));

        assertThatThrownBy(() -> repository.save(stale)).isInstanceOf(ObjectOptimisticLockingFailureException.class);
        assertThat(repository.findById(A).orElseThrow().getStatus()).isEqualTo(StreamSessionStatus.CONNECTING);
    }

    @Test
    void saveAndFlushTurnsStaleCopyIntoPortConflict() {
        repository.save(StreamSession.prepare(A, 10L, 20L, HASH_A, T0.plusSeconds(300)));
        StreamSession first = repository.findById(A).orElseThrow();
        StreamSession stale = repository.findById(A).orElseThrow();

        first.markConnecting("mtx-conn-1");
        repository.saveAndFlush(first);
        stale.close(T0.plusSeconds(1));

        assertThatThrownBy(() -> repository.saveAndFlush(stale))
                .isInstanceOf(StreamSessionConflictException.class)
                .hasCauseInstanceOf(ObjectOptimisticLockingFailureException.class);
        assertThat(repository.findById(A).orElseThrow().getStatus()).isEqualTo(StreamSessionStatus.CONNECTING);
    }

    @Test
    void saveAndFlushTurnsSecondValidSessionIntoPortConflict() {
        repository.saveAndFlush(StreamSession.prepare(A, 10L, 20L, HASH_A, T0.plusSeconds(300)));

        assertThatThrownBy(() -> repository.saveAndFlush(StreamSession.prepare(B, 10L, 20L, HASH_B, T0.plusSeconds(300))))
                .isInstanceOf(StreamSessionConflictException.class)
                .hasCauseInstanceOf(DataIntegrityViolationException.class);
        assertThat(repository.findById(B)).isEmpty();
    }

    @Test
    void saveAndFlushKeepsOtherConstraintViolationsAsIs() {
        repository.saveAndFlush(StreamSession.prepare(A, 10L, 20L, HASH_A, T0.plusSeconds(300)));

        // 다른 방송·같은 자격증명 해시: 예상된 경쟁이 아니므로 포트 충돌로 바꾸지 않는다
        assertThatThrownBy(() -> repository.saveAndFlush(StreamSession.prepare(B, 11L, 20L, HASH_A, T0.plusSeconds(300))))
                .isInstanceOf(DataIntegrityViolationException.class)
                .isNotInstanceOf(StreamSessionConflictException.class);
    }
}
