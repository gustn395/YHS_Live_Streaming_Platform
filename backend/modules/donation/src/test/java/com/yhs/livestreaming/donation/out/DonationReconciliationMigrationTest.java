package com.yhs.livestreaming.donation.out;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** DN-T052: 대사 컬럼이 생기기 전의 주문도 복구·취소 감지 대상에 들어간다(DN-D033 (5)). */
@Testcontainers
class DonationReconciliationMigrationTest {

    @Container
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private final DriverManagerDataSource dataSource = new DriverManagerDataSource(postgres.getJdbcUrl(),
            postgres.getUsername(), postgres.getPassword());
    private final JdbcTemplate jdbc = new JdbcTemplate(dataSource);

    private long order(String status) {
        return jdbc.queryForObject("INSERT INTO donation_orders (order_id, client_request_id, broadcast_id, donor_id, "
                + "recipient_id, amount, status, payment_key, expires_at, created_at, updated_at) VALUES "
                + "(gen_random_uuid(), gen_random_uuid(), 7, 42, 9, 5000, ?, ?, '2026-12-24T08:30:00Z', "
                + "'2026-12-24T08:00:00Z', '2026-12-24T08:10:00Z') RETURNING id", Long.class, status, "key-" + status);
    }

    private Map<String, Object> converted(long id) {
        return jdbc.queryForMap("SELECT o.unknown_since = o.updated_at AS since_kept, "
                + "o.next_lookup_at <= now() AS due_now, o.next_lookup_at = d.completed_at + interval '1 day' AS daily, "
                + "o.lookup_count, o.updated_at = '2026-12-24T08:10:00Z' AS updated_kept, "
                + "o.next_lookup_at IS NULL AS unscheduled "
                + "FROM donation_orders o LEFT JOIN donations d ON d.order_id = o.id WHERE o.id = ?", id);
    }

    @Test
    void existingOrdersEnterReconciliation() {
        Flyway.configure().dataSource(dataSource).target("20261224.2").load().migrate();
        long approving = order("APPROVING");
        long unknown = order("UNKNOWN");
        long completed = order("COMPLETED");
        long failed = order("FAILED");
        jdbc.update("INSERT INTO donations (order_id, broadcast_id, donor_id, recipient_id, amount, completed_at) "
                + "VALUES (?, 7, 42, 9, 5000, '2026-12-24T08:11:00Z')", completed);

        Flyway.configure().dataSource(dataSource).load().migrate();

        // APPROVING의 고착은 선점 시각인 updated_at으로 판정하므로 그대로 두면 된다
        assertThat(converted(approving)).containsEntry("updated_kept", true).containsEntry("unscheduled", true);
        assertThat(converted(unknown)).containsEntry("since_kept", true).containsEntry("due_now", true)
                .containsEntry("lookup_count", 0);
        assertThat(converted(completed)).containsEntry("daily", true).containsEntry("lookup_count", 0);
        assertThat(converted(failed)).containsEntry("unscheduled", true);
    }
}
