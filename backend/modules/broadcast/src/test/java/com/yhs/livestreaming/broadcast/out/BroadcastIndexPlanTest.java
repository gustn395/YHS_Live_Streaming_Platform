package com.yhs.livestreaming.broadcast.out;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.broadcast.app.ExpiryTarget;
import com.yhs.livestreaming.global.persistence.GlobalJpaConfig;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * BC-T039: 부분 인덱스 3개를 대표 쿼리가 쓸 수 있는지만 확인한다(BC-D023). {@code enable_seqscan=off}로 플래너가 인덱스를 고를 수
 * 있는지를 보는 것이며 성능 검증이 아니다. 실제 목록 성능은 BC-W04에서 검증했다. BC-W10 자동 종료 대상 조회(첫 페이지·keyset 후속
 * 페이지)는 Repository가 실제로 만든 SQL에 같은 값을 바인딩해 {@code EXPLAIN}하고 같은 부분 인덱스를 쓸 수 있는지 확인한다(BC-D066 (3)).
 */
@DataJpaTest(properties = {"spring.jpa.hibernate.ddl-auto=validate",
        "spring.jpa.properties.hibernate.session_factory.statement_inspector="
                + "com.yhs.livestreaming.broadcast.out.CapturedSql"})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({BroadcastRepositoryAdapter.class, GlobalJpaConfig.class})
@Testcontainers
class BroadcastIndexPlanTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private BroadcastRepositoryAdapter repository;

    @BeforeEach
    void disableSeqScan() {
        // 테스트 트랜잭션 안에서만 적용된다(SET LOCAL)
        jdbc.execute("SET LOCAL enable_seqscan = off");
    }

    private String plan(String sql) {
        List<String> lines = jdbc.queryForList("EXPLAIN " + sql, String.class);
        return String.join("\n", lines);
    }

    @Test
    void publicListByStatusCanUseStatusCreatedAtIndex() {
        assertThat(plan("""
                SELECT id FROM broadcasts
                WHERE deleted_at IS NULL AND status = 'LIVE'
                ORDER BY created_at DESC LIMIT 20
                """)).contains("ix_broadcasts_status_created_at");
    }

    @Test
    void myBroadcastsCanUseOwnerCreatedAtIndex() {
        assertThat(plan("""
                SELECT id FROM broadcasts
                WHERE deleted_at IS NULL AND owner_id = 1
                ORDER BY created_at DESC LIMIT 20
                """)).contains("ix_broadcasts_owner_created_at");
    }

    @Test
    void expiredInterruptedCanUseDeadlineIndex() {
        assertThat(plan("""
                SELECT id FROM broadcasts
                WHERE status = 'INTERRUPTED' AND reconnect_deadline_at <= TIMESTAMPTZ '2026-12-01 05:00:00+00'
                """)).contains("ix_broadcasts_interrupted_deadline");
    }

    @Test
    void generatedFirstExpiryPageCanUseDeadlineIndex() { // BC-T023·T069
        Instant now = Instant.parse("2026-12-05T06:00:00Z");
        CapturedSql.clear();
        repository.findExpiredInterrupted(now, null, 100);

        // 실제 생성 SQL에 Repository가 넘긴 순서대로 값을 바인딩해 EXPLAIN한다(now, limit).
        assertThat(explainLastQuery(List.of(at(now), 100))).contains("ix_broadcasts_interrupted_deadline");
    }

    @Test
    void generatedNextExpiryPageCanUseDeadlineIndex() { // BC-T069, CodeRabbit R4: keyset 후속 페이지
        Instant now = Instant.parse("2026-12-05T06:00:00Z");
        Instant afterDeadline = now.minusSeconds(30);
        CapturedSql.clear();
        repository.findExpiredInterrupted(now, new ExpiryTarget(7L, afterDeadline), 100);

        // now, 마지막으로 읽은 행의 마감(두 번: 더 늦은 마감 / 같은 마감), 그 행의 id, limit
        assertThat(explainLastQuery(List.of(at(now), at(afterDeadline), at(afterDeadline), 7L, 100)))
                .contains("ix_broadcasts_interrupted_deadline");
    }

    private String explainLastQuery(List<Object> binds) {
        List<String> queries = CapturedSql.broadcastQueries();
        String sql = queries.get(queries.size() - 1);
        assertThat(sql.chars().filter(c -> c == '?').count()).isEqualTo(binds.size());
        assertThat(sql.toLowerCase()).contains("'interrupted'"); // 부분 인덱스 조건과 맞도록 상태는 리터럴
        return String.join(System.lineSeparator(), jdbc.query("EXPLAIN " + sql, ps -> {
            for (int i = 0; i < binds.size(); i++) {
                ps.setObject(i + 1, binds.get(i));
            }
        }, (rs, row) -> rs.getString(1)));
    }

    private static java.time.OffsetDateTime at(Instant instant) {
        return instant.atOffset(java.time.ZoneOffset.UTC);
    }
}
