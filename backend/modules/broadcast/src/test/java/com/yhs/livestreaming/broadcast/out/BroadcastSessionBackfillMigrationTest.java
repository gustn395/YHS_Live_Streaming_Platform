package com.yhs.livestreaming.broadcast.out;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * BC-T066 backfill: 사용한 세션 이력 마이그레이션은 BC-W08까지 시작된 방송의 현재 세션을 이력으로 채운다(BC-D059 (6)). 이력 테이블
 * 직전 버전까지 적용한 DB에 4가지 상태 행을 넣고 나머지를 적용해 확인한다.
 */
@Testcontainers
class BroadcastSessionBackfillMigrationTest {

    @Container
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private static final Instant T0 = Instant.parse("2026-12-01T05:00:00.123456Z");
    private static final UUID LIVE = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID INTERRUPTED = UUID.fromString("00000000-0000-4000-8000-000000000002");
    private static final UUID ENDED = UUID.fromString("00000000-0000-4000-8000-000000000003");

    @Test
    void startedBroadcastsGetTheirCurrentSessionAsUsedAndReadyGetsNone() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(),
                postgres.getPassword());
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        Flyway.configure().dataSource(dataSource).target("20261201.1").load().migrate();

        long ready = insert(jdbc, "READY", null, null, null, null, null);
        long live = insert(jdbc, "LIVE", LIVE, T0, null, null, null);
        long interrupted = insert(jdbc, "INTERRUPTED", INTERRUPTED, T0, T0.plusSeconds(10), T0.plusSeconds(190), null);
        long ended = insert(jdbc, "ENDED", ENDED, T0, null, null, T0.plusSeconds(30));

        Flyway.configure().dataSource(dataSource).load().migrate();

        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT broadcast_id, stream_session_id, used_at FROM broadcast_stream_sessions ORDER BY broadcast_id");
        assertThat(rows).extracting(row -> row.get("broadcast_id")).containsExactly(live, interrupted, ended);
        assertThat(rows).extracting(row -> row.get("stream_session_id")).containsExactly(LIVE, INTERRUPTED, ENDED);
        assertThat(rows).extracting(row -> ((Timestamp) row.get("used_at")).toInstant()).containsOnly(T0);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM broadcast_stream_sessions WHERE broadcast_id = ?",
                Long.class, ready)).isZero();
    }

    private static long insert(JdbcTemplate jdbc, String status, UUID session, Instant started, Instant interrupted,
                               Instant deadline, Instant ended) {
        return jdbc.queryForObject("""
                INSERT INTO broadcasts (owner_id, title, stream_path_id, status, active_stream_session_id, started_at,
                    interrupted_at, reconnect_deadline_at, ended_at, version, created_at, updated_at)
                VALUES (1, 't', ?, ?, ?, ?, ?, ?, ?, 0, now(), now()) RETURNING id
                """, Long.class, UUID.randomUUID().toString().replace("-", ""), status, session, ts(started),
                ts(interrupted), ts(deadline), ts(ended));
    }

    private static Timestamp ts(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }
}
