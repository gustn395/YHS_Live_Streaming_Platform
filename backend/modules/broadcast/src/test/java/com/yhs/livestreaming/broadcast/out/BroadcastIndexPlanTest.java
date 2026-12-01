package com.yhs.livestreaming.broadcast.out;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * BC-T039: 부분 인덱스 3개를 대표 쿼리가 쓸 수 있는지만 확인한다(BC-D023). {@code enable_seqscan=off}로 플래너가 인덱스를 고를 수
 * 있는지를 보는 것이며 성능 검증이 아니다. 실제 목록 성능은 BC-W04, Scheduler 쿼리는 BC-W10에서 검증한다.
 */
@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Testcontainers
class BroadcastIndexPlanTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Autowired
    private JdbcTemplate jdbc;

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
}
