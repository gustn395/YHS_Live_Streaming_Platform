package com.yhs.livestreaming.donation.out;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import com.yhs.livestreaming.donation.domain.DonationOrderStatus;

/** DN-T001·T004·T034·T039: Flyway 스키마(V20261224_1). 열 타입, 업무 제약, UNIQUE, 외래 키 없음. 앱 검증을 거치지 않고 SQL로 넣는다. */
@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Testcontainers
class DonationOrderSchemaTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Autowired
    private JdbcTemplate jdbc;

    /** 정상 행에서 넘긴 열만 바꿔 넣는다. 성공이면 "OK", 실패면 위반한 제약 이름(없으면 SQLSTATE). */
    private String insert(Object... overrides) {
        Map<String, Object> row = new HashMap<>(Map.of("order_id", UUID.randomUUID(), "client_request_id",
                UUID.randomUUID(), "donor_id", 42L, "recipient_id", 9L, "amount", 1_000L, "status", "PENDING"));
        for (int i = 0; i < overrides.length; i += 2) {
            row.put((String) overrides[i], overrides[i + 1]);
        }
        List<String> columns = List.copyOf(row.keySet());
        try {
            jdbc.update("INSERT INTO donation_orders (broadcast_id, expires_at, created_at, updated_at, "
                    + String.join(", ", columns) + ") VALUES (7, now(), now(), now(), "
                    + columns.stream().map(c -> "?").collect(Collectors.joining(", ")) + ")",
                    columns.stream().map(row::get).toArray());
            return "OK";
        } catch (DataAccessException e) {
            // 가장 안쪽 원인을 쓰지 않는다. 이미 실패한 트랜잭션이면 드라이버가 앞선 위반을 원인으로 달아 그 이름을 다시 읽게 된다
            SQLException cause = (SQLException) e.getCause();
            if (!cause.getSQLState().startsWith("23")) {
                return cause.getSQLState();
            }
            java.util.regex.Matcher name = java.util.regex.Pattern.compile("constraint \"(\\w+)\"")
                    .matcher(cause.getMessage());
            return name.find() ? name.group(1) : cause.getSQLState();
        }
    }

    @Test
    void columnsHaveExpectedTypesAndNoSensitivePaymentData() {
        Map<String, String> types = jdbc.queryForList("""
                SELECT column_name, data_type || ' ' || is_nullable AS type
                FROM information_schema.columns WHERE table_name = 'donation_orders'
                """).stream().collect(Collectors.toMap(r -> (String) r.get("column_name"), r -> (String) r.get("type")));

        assertThat(types).containsExactlyInAnyOrderEntriesOf(Map.ofEntries(
                Map.entry("id", "bigint NO"),
                Map.entry("order_id", "uuid NO"),
                Map.entry("client_request_id", "uuid NO"),
                Map.entry("broadcast_id", "bigint NO"),
                Map.entry("donor_id", "bigint NO"),
                Map.entry("recipient_id", "bigint NO"),
                Map.entry("amount", "bigint NO"),
                Map.entry("message", "character varying YES"),
                Map.entry("status", "character varying NO"),
                Map.entry("payment_key", "character varying YES"),
                Map.entry("failure_code", "character varying YES"),
                Map.entry("unknown_since", "timestamp with time zone YES"),
                Map.entry("next_lookup_at", "timestamp with time zone YES"),
                Map.entry("lookup_count", "integer NO"),
                Map.entry("unresolved_logged_at", "timestamp with time zone YES"),
                Map.entry("partial_canceled_at", "timestamp with time zone YES"),
                Map.entry("lookup_failure_status", "character varying YES"),
                Map.entry("webhook_first_received_at", "timestamp with time zone YES"),
                Map.entry("webhook_lookup_allowed_at", "timestamp with time zone YES"),
                Map.entry("webhook_receipt_no", "bigint NO"),
                Map.entry("expires_at", "timestamp with time zone NO"),
                Map.entry("created_at", "timestamp with time zone NO"),
                Map.entry("updated_at", "timestamp with time zone NO")));
    }

    @ParameterizedTest
    @EnumSource(DonationOrderStatus.class)
    void acceptsEveryDomainStatus(DonationOrderStatus status) {
        assertThat(insert("status", status.name())).isEqualTo("OK");
    }

    @Test
    void aLookupRequestNeedsTheTimeItMayStart() { // DN-T063
        assertThat(insert("webhook_first_received_at", OffsetDateTime.now()))
                .isEqualTo("ck_donation_orders_webhook_request");
    }

    @Test
    void theTimeALookupMayStartOutlivesTheRequest() { // DN-T063
        assertThat(insert("webhook_lookup_allowed_at", OffsetDateTime.now())).isEqualTo("OK");
    }

    @Test
    void rejectsUnknownStatus() {
        assertThat(insert("status", "RECONCILING")).isEqualTo("ck_donation_orders_status");
    }

    @Test
    void acceptsAmountBounds() {
        assertThat(insert("amount", 1_000L)).isEqualTo("OK");
        assertThat(insert("amount", 1_000_000L)).isEqualTo("OK");
    }

    @Test
    void rejectsAmountBelowTheMinimum() {
        assertThat(insert("amount", 999L)).isEqualTo("ck_donation_orders_amount");
    }

    @Test
    void rejectsAmountAboveTheMaximum() {
        assertThat(insert("amount", 1_000_001L)).isEqualTo("ck_donation_orders_amount");
    }

    @Test
    void acceptsMessageOf300CodePoints() {
        assertThat(insert("message", "😀".repeat(300))).isEqualTo("OK");
    }

    @Test
    void rejectsMessageOf301Characters() {
        assertThat(insert("message", "가".repeat(301))).isEqualTo("22001");
    }

    @Test
    void rejectsEmptyMessage() {
        assertThat(insert("message", "")).isEqualTo("ck_donation_orders_message_not_empty");
    }

    @Test
    void rejectsDonationToOneself() {
        assertThat(insert("recipient_id", 42L)).isEqualTo("ck_donation_orders_not_self");
    }

    @Test
    void orderIdIsUnique() {
        UUID orderId = UUID.randomUUID();
        assertThat(insert("order_id", orderId)).isEqualTo("OK");
        assertThat(insert("order_id", orderId)).isEqualTo("uk_donation_orders_order_id");
    }

    @Test
    void clientRequestIdIsUniquePerDonor() {
        UUID requestId = UUID.randomUUID();
        assertThat(insert("client_request_id", requestId)).isEqualTo("OK");
        assertThat(insert("client_request_id", requestId, "donor_id", 43L)).as("다른 후원자").isEqualTo("OK");
        assertThat(insert("client_request_id", requestId)).isEqualTo("uk_donation_orders_donor_client_request");
    }

    @Test
    void paymentKeyIsUniqueButMayBeMissing() {
        assertThat(insert()).isEqualTo("OK");
        assertThat(insert()).as("NULL은 여러 개").isEqualTo("OK");
        assertThat(insert("payment_key", "k1")).isEqualTo("OK");
        assertThat(insert("payment_key", "k1")).isEqualTo("uk_donation_orders_payment_key");
    }

    @Test
    void hasNoForeignKeys() {
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM pg_constraint WHERE conrelid = 'donation_orders'::regclass AND contype = 'f'
                """, Long.class)).isZero();
    }

    /** 승인 거절 코드와 대사의 실패 상태는 함께 저장될 수 없다(DN-D032 (5)). */
    @Test
    void acceptsOneKindOfFailureEvidence() { // DN-T046
        assertThat(insert("status", "FAILED", "failure_code", "REJECT_CARD_COMPANY")).isEqualTo("OK");
        assertThat(insert("status", "FAILED", "lookup_failure_status", "ABORTED")).isEqualTo("OK");
        assertThat(insert("status", "FAILED", "lookup_failure_status", "EXPIRED")).isEqualTo("OK");
    }

    /** 위반하면 트랜잭션이 중단되므로 사례마다 따로 돈다. */
    @ParameterizedTest
    @CsvSource({"FAILED, ABORTED, REJECT_CARD_COMPANY", "UNKNOWN, ABORTED,", "FAILED, DONE,"})
    void rejectsContradictoryFailureEvidence(String status, String lookupFailureStatus, String failureCode) { // DN-T046
        assertThat(insert("status", status, "lookup_failure_status", lookupFailureStatus, "failure_code", failureCode))
                .isEqualTo("ck_donation_orders_lookup_failure_status");
    }
}
