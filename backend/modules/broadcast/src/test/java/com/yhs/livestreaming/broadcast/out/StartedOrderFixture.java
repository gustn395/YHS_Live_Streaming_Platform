package com.yhs.livestreaming.broadcast.out;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.springframework.jdbc.core.JdbcTemplate;

/** 시작한 방송 조회의 측정·회귀 테스트가 함께 쓰는 대표 분포(BC-D083). RF-04 측정 E2와 같은 분포다. */
final class StartedOrderFixture {

    private StartedOrderFixture() {
    }

    /**
     * 1~10000 LIVE, 10001~11000 INTERRUPTED, 11001~12000 READY, 그 뒤 ENDED. READY·ENDED의 5%는 논리 삭제. 시작 시각은 번호와
     * 섞는다(곱셈 해시). 실제 서비스는 등록 순서와 시작 순서가 비슷해 이 분포보다 저장 순서가 가지런하다.
     */
    static void insert(JdbcTemplate jdbc, int total) {
        jdbc.update("""
                INSERT INTO broadcasts (owner_id, title, stream_path_id, status, active_stream_session_id, started_at,
                    interrupted_at, reconnect_deadline_at, ended_at, deleted_at, version, created_at, updated_at)
                SELECT (i %% 200) + 1, '방송 ' || i, md5('started-order-' || i), s.status,
                       CASE WHEN s.status = 'READY' THEN NULL ELSE gen_random_uuid() END,
                       CASE WHEN s.status = 'READY' THEN NULL ELSE s.started END,
                       CASE WHEN s.status = 'INTERRUPTED' THEN s.started + interval '60 seconds' END,
                       CASE WHEN s.status = 'INTERRUPTED' THEN s.started + interval '240 seconds' END,
                       CASE WHEN s.status = 'ENDED' THEN s.started + interval '1 hour' END,
                       CASE WHEN s.status IN ('READY', 'ENDED') AND i %% 20 = 0 THEN now() END,
                       0, TIMESTAMPTZ '2026-11-01 00:00:00+00', TIMESTAMPTZ '2026-11-01 00:00:00+00'
                FROM generate_series(1, %d) AS i
                CROSS JOIN LATERAL (SELECT
                       CASE WHEN i <= 10000 THEN 'LIVE' WHEN i <= 11000 THEN 'INTERRUPTED'
                            WHEN i <= 12000 THEN 'READY' ELSE 'ENDED' END AS status,
                       TIMESTAMPTZ '2026-12-01 00:00:00+00' + ((i::bigint * 7919) %% %d) * interval '1 second' AS started) s
                """.formatted(total, total));
    }

    /** {@code findStarted}가 만든 SQL의 자리표시자 순서(커서 시각, 상한, 커서 시각, 커서 ID, 개수)대로 값을 넣는다. */
    static void bind(PreparedStatement statement, Instant after, long afterId, Instant before, int limit)
            throws SQLException {
        OffsetDateTime cursor = after.atOffset(ZoneOffset.UTC);
        statement.setObject(1, cursor);
        statement.setObject(2, before.atOffset(ZoneOffset.UTC));
        statement.setObject(3, cursor);
        statement.setLong(4, afterId);
        statement.setInt(5, limit);
    }
}
