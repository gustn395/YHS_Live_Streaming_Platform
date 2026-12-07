package com.yhs.livestreaming.streaming.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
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
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Flyway 스키마 제약(V20261207_1). ST-T005 ST-W07 몫: 방송당 유효 세션 하나(부분 UNIQUE, ST-D012). ST-T003 ST-W07 몫: 자격증명 원문 열이
 * 없고 해시만 UNIQUE로 저장(ST-D014). 상태별 불변식 CHECK(ST-D011, ④ 보완: PREPARING에서 온 CLOSED·FAILED는 연결 식별자·시작 시각 없이 허용).
 * 엔티티를 거치지 않고 SQL로 넣어 DB가 스스로 막는지 본다.
 */
@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Testcontainers
class StreamSessionSchemaConstraintTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private static final Instant T0 = Instant.parse("2026-12-07T05:00:00Z");
    private static final AtomicInteger SEQ = new AtomicInteger();

    @Autowired
    private JdbcTemplate jdbc;

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM stream_sessions");
    }

    private static String hash() {
        return String.format("%064x", SEQ.incrementAndGet());
    }

    private void insert(long broadcastId, String status, String connectionId, Instant startedAt, Instant endedAt) {
        insert(UUID.randomUUID(), broadcastId, status, connectionId, hash(), startedAt, endedAt);
    }

    private void insert(UUID id, long broadcastId, String status, String connectionId, String hash, Instant startedAt,
                        Instant endedAt) {
        jdbc.update("""
                INSERT INTO stream_sessions (id, broadcast_id, publisher_id, status, connection_id, credential_hash,
                    credential_expires_at, started_at, ended_at, version, created_at, updated_at)
                VALUES (?, ?, 20, ?, ?, ?, ?, ?, ?, 0, ?, ?)
                """, id, broadcastId, status, connectionId, hash, Timestamp.from(T0.plusSeconds(300)),
                ts(startedAt), ts(endedAt), Timestamp.from(T0), Timestamp.from(T0));
    }

    private static Timestamp ts(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    /** 상태별로 DB가 받아들이는 열 조합. */
    static Stream<Arguments> invariantRows() {
        Instant s = T0.plusSeconds(10);
        Instant e = T0.plusSeconds(20);
        return Stream.of(
                Arguments.of("PREPARING", null, null, null),
                Arguments.of("CONNECTING", "c", null, null),
                Arguments.of("ACTIVE", "c", s, null),
                Arguments.of("STOPPING", "c", s, null),
                Arguments.of("CLOSED", null, null, e),      // PREPARING에서 종료·대체
                Arguments.of("CLOSED", "c", null, e),       // CONNECTING에서 종료
                Arguments.of("CLOSED", "c", s, e),          // ACTIVE·STOPPING에서
                Arguments.of("FAILED", null, null, e),      // PREPARING 만료 정리
                Arguments.of("FAILED", "c", null, e));      // CONNECTING 실패
    }

    @ParameterizedTest(name = "{0} connection={1} started={2} ended={3}")
    @MethodSource("invariantRows")
    void acceptsRowsThatMatchStateInvariants(String status, String connectionId, Instant startedAt, Instant endedAt) {
        assertThatCode(() -> insert(1L, status, connectionId, startedAt, endedAt)).doesNotThrowAnyException();
    }

    /** 상태 불변식을 어기는 조합. */
    static Stream<Arguments> violatingRows() {
        Instant s = T0.plusSeconds(10);
        Instant e = T0.plusSeconds(20);
        return Stream.of(
                Arguments.of("UNKNOWN", null, null, null),
                Arguments.of("PREPARING", "c", null, null),
                Arguments.of("PREPARING", null, null, e),
                Arguments.of("CONNECTING", null, null, null),
                Arguments.of("CONNECTING", "c", s, null),
                Arguments.of("ACTIVE", "c", null, null),
                Arguments.of("ACTIVE", null, s, null),
                Arguments.of("ACTIVE", "c", s, e),
                Arguments.of("STOPPING", "c", null, null),
                Arguments.of("CLOSED", "c", s, null),
                Arguments.of("CLOSED", null, s, e),         // 시작했는데 연결 식별자 없음
                Arguments.of("CLOSED", "c", e, s),          // 종료가 시작보다 이름
                Arguments.of("FAILED", "c", s, e),          // 실제 송출 뒤 FAILED 없음
                Arguments.of("FAILED", null, null, null));
    }

    @ParameterizedTest(name = "{0} connection={1} started={2} ended={3}")
    @MethodSource("violatingRows")
    void rejectsRowsThatBreakStateInvariants(String status, String connectionId, Instant startedAt, Instant endedAt) {
        assertThatThrownBy(() -> insert(1L, status, connectionId, startedAt, endedAt))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void onlyOneValidSessionPerBroadcast() {
        insert(1L, "PREPARING", null, null, null);

        for (String valid : List.of("PREPARING", "CONNECTING", "ACTIVE", "STOPPING")) {
            String connection = valid.equals("PREPARING") ? null : "c";
            Instant started = valid.equals("ACTIVE") || valid.equals("STOPPING") ? T0.plusSeconds(1) : null;
            assertThatThrownBy(() -> insert(1L, valid, connection, started, null))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("ux_stream_sessions_valid_broadcast");
        }
    }

    @Test
    void endedSessionsDoNotCountAndOtherBroadcastsAreIndependent() {
        insert(1L, "CLOSED", null, null, T0.plusSeconds(1));
        insert(1L, "CLOSED", "c", T0.plusSeconds(1), T0.plusSeconds(2));
        insert(1L, "FAILED", null, null, T0.plusSeconds(3));

        assertThatCode(() -> insert(1L, "PREPARING", null, null, null)).doesNotThrowAnyException();
        assertThatCode(() -> insert(2L, "PREPARING", null, null, null)).doesNotThrowAnyException();
    }

    @Test
    void credentialHashIsUniqueAndLowercaseHex() {
        String same = hash();
        insert(UUID.randomUUID(), 1L, "CLOSED", null, same, null, T0.plusSeconds(1));

        assertThatThrownBy(() -> insert(UUID.randomUUID(), 2L, "PREPARING", null, same, null, null))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uk_stream_sessions_credential_hash");
        assertThatThrownBy(() -> insert(UUID.randomUUID(), 3L, "PREPARING", null, "A".repeat(64), null, null))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> insert(UUID.randomUUID(), 4L, "PREPARING", null, "a".repeat(63), null, null))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void storesNoPlainCredentialColumn() {
        List<String> columns = jdbc.queryForList(
                "SELECT column_name FROM information_schema.columns WHERE table_name = 'stream_sessions' ORDER BY column_name",
                String.class);

        assertThat(columns).containsExactlyInAnyOrder("id", "broadcast_id", "publisher_id", "status", "connection_id",
                "credential_hash", "credential_expires_at", "started_at", "ended_at", "version", "created_at", "updated_at");
    }
}
