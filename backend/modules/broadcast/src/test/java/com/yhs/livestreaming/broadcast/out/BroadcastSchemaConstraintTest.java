package com.yhs.livestreaming.broadcast.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * BC-T037: 도메인을 거치지 않는 SQL(Fixture 등)도 상태 불변식을 어기지 못한다(BC-D022, BC-D014). BC-T066: 사용한 세션 이력의
 * UNIQUE·FK(BC-D059). 각 테스트는 트랜잭션이 롤백된다.
 */
@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Testcontainers
class BroadcastSchemaConstraintTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private static final Instant T0 = Instant.parse("2026-12-01T05:00:00Z");
    private static final Instant T1 = T0.plusSeconds(10);
    private static final Instant T2 = T1.plusSeconds(180);
    private static final Instant T3 = T0.plusSeconds(300);
    private static final UUID S = UUID.fromString("00000000-0000-4000-8000-00000000000a");
    private static final AtomicInteger SEQ = new AtomicInteger();

    @Autowired
    private JdbcTemplate jdbc;

    /** status, session, started, interrupted, deadline, ended, deleted */
    private void insert(String status, UUID session, Instant started, Instant interrupted, Instant deadline,
                        Instant ended, Instant deleted) {
        insertWithPath(String.format("%032d", SEQ.incrementAndGet()), status, session, started, interrupted, deadline, ended,
                deleted);
    }

    private void insertWithPath(String pathId, String status, UUID session, Instant started, Instant interrupted,
                                Instant deadline, Instant ended, Instant deleted) {
        jdbc.update("""
                INSERT INTO broadcasts (owner_id, title, description, stream_path_id, status, active_stream_session_id,
                    started_at, interrupted_at, reconnect_deadline_at, ended_at, deleted_at, version, created_at, updated_at)
                VALUES (1, 't', NULL, ?, ?, ?, ?, ?, ?, ?, ?, 0, now(), now())
                """, pathId, status, session, ts(started), ts(interrupted), ts(deadline), ts(ended), ts(deleted));
    }

    private static Timestamp ts(Instant i) {
        return i == null ? null : Timestamp.from(i);
    }

    static java.util.stream.Stream<Arguments> validRows() {
        return java.util.stream.Stream.of(
                Arguments.of("READY", null, null, null, null, null, null),
                Arguments.of("READY", null, null, null, null, null, T3),
                Arguments.of("LIVE", S, T0, null, null, null, null),
                Arguments.of("LIVE", S, T0, T1, null, null, null),
                Arguments.of("INTERRUPTED", S, T0, T1, T2, null, null),
                Arguments.of("ENDED", S, T0, null, null, T3, null),
                Arguments.of("ENDED", S, T0, T1, T2, T3, null),
                Arguments.of("ENDED", S, T0, T1, T2, T3, T3));
    }

    @ParameterizedTest
    @MethodSource("validRows")
    void acceptsRowsThatSatisfyInvariants(String status, UUID session, Instant started, Instant interrupted,
                                          Instant deadline, Instant ended, Instant deleted) {
        assertThatCode(() -> insert(status, session, started, interrupted, deadline, ended, deleted))
                .doesNotThrowAnyException();
    }

    static java.util.stream.Stream<Arguments> invalidRows() {
        return java.util.stream.Stream.of(
                // 상태 값
                Arguments.of("PAUSED", null, null, null, null, null, null),
                // READY: 시작·세션·중단·마감·종료 없음
                Arguments.of("READY", S, null, null, null, null, null),
                Arguments.of("READY", null, T0, null, null, null, null),
                Arguments.of("READY", null, null, null, null, T3, null),
                // LIVE: 시작·세션 필수, 마감·종료 없음
                Arguments.of("LIVE", null, T0, null, null, null, null),
                Arguments.of("LIVE", S, null, null, null, null, null),
                Arguments.of("LIVE", S, T0, T1, T2, null, null),
                Arguments.of("LIVE", S, T0, null, null, T3, null),
                // INTERRUPTED: 중단·마감 필수, 종료 없음
                Arguments.of("INTERRUPTED", S, T0, T1, null, null, null),
                Arguments.of("INTERRUPTED", S, T0, null, T2, null, null),
                Arguments.of("INTERRUPTED", S, T0, T1, T2, T3, null),
                // ENDED: 시작·세션·종료 필수(READY→ENDED 없음)
                Arguments.of("ENDED", null, null, null, null, T3, null),
                Arguments.of("ENDED", S, null, null, null, T3, null),
                Arguments.of("ENDED", null, T0, null, null, T3, null),
                // 마감이 있으면 중단 시각 필수
                Arguments.of("ENDED", S, T0, null, T2, T3, null),
                // 시각 선후: 시작 ≤ 중단 < 마감, 시작 ≤ 종료, 중단 ≤ 종료
                Arguments.of("INTERRUPTED", S, T1, T0, T2, null, null),
                Arguments.of("INTERRUPTED", S, T0, T1, T1, null, null),
                Arguments.of("ENDED", S, T3, null, null, T0, null),
                Arguments.of("ENDED", S, T0, T3, T3.plusSeconds(180), T1, null),
                // 논리 삭제는 READY·ENDED만
                Arguments.of("LIVE", S, T0, null, null, null, T3),
                Arguments.of("INTERRUPTED", S, T0, T1, T2, null, T3));
    }

    @ParameterizedTest
    @MethodSource("invalidRows")
    void rejectsRowsThatBreakInvariants(String status, UUID session, Instant started, Instant interrupted,
                                        Instant deadline, Instant ended, Instant deleted) {
        assertThatThrownBy(() -> insert(status, session, started, interrupted, deadline, ended, deleted))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void streamPathIdIsUnique() {
        insertWithPath("e".repeat(32), "READY", null, null, null, null, null, null);

        assertThatThrownBy(() -> insertWithPath("e".repeat(32), "READY", null, null, null, null, null, null))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void reconnectGraceIsNotDefinedInSchema() {
        String ddl = String.join("\n", jdbc.queryForList(
                "SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conrelid = 'broadcasts'::regclass", String.class));

        assertThat(ddl).doesNotContain("180").doesNotContainIgnoringCase("interval");
    }

    // ---- 사용한 세션 이력 (BC-D059, BC-T066) ----

    private long liveBroadcastId() {
        String path = String.format("%032d", SEQ.incrementAndGet());
        insertWithPath(path, "LIVE", S, T0, null, null, null, null);
        return jdbc.queryForObject("SELECT id FROM broadcasts WHERE stream_path_id = ?", Long.class, path);
    }

    private void insertUsedSession(long broadcastId, UUID session) {
        jdbc.update("INSERT INTO broadcast_stream_sessions (broadcast_id, stream_session_id, used_at) VALUES (?, ?, ?)",
                broadcastId, session, ts(T0));
    }

    @Test
    void usedSessionIsUniquePerBroadcast() {
        long id = liveBroadcastId();
        long other = liveBroadcastId();
        insertUsedSession(id, S);

        assertThatCode(() -> insertUsedSession(other, S)).doesNotThrowAnyException(); // 다른 방송은 별개
        assertThatThrownBy(() -> insertUsedSession(id, S)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void usedSessionRequiresExistingBroadcast() {
        assertThatThrownBy(() -> insertUsedSession(Long.MAX_VALUE, S))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
