package com.yhs.livestreaming.donation.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.yhs.livestreaming.donation.app.DonationOrderRepository;
import com.yhs.livestreaming.donation.app.DonationSettlementService;
import com.yhs.livestreaming.donation.app.DuplicatePaymentKeyException;
import com.yhs.livestreaming.donation.app.GatewayPayment;
import com.yhs.livestreaming.donation.app.GatewayPaymentStatus;
import com.yhs.livestreaming.donation.domain.DonationAmount;
import com.yhs.livestreaming.donation.domain.DonationMessage;
import com.yhs.livestreaming.donation.domain.DonationOrder;
import com.yhs.livestreaming.donation.domain.DonationOrderStatus;
import com.yhs.livestreaming.global.persistence.GlobalJpaConfig;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * DN-T008·T009·T013·T034·T042·T044·T045: 승인 선점·결과 전이·후원·Outbox 저장을 실제 PostgreSQL에서 본다. 트랜잭션이 실제로 커밋·롤백되도록
 * 테스트 트랜잭션을 끈다.
 */
@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({DonationOrderRepositoryAdapter.class, DonationRepositoryAdapter.class, DonationOutboxRepositoryAdapter.class,
        DonationSettlementService.class, GlobalJpaConfig.class, DonationSettlementPersistenceTest.FixedClock.class})
@Testcontainers
@ExtendWith(OutputCaptureExtension.class)
class DonationSettlementPersistenceTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private static final long DONOR = 42;
    private static final Instant NOW = Instant.parse("2026-12-24T08:00:00.123456Z");
    private static final Instant EXPIRES = NOW.plus(Duration.ofMinutes(30));

    /** DB 정밀도보다 세밀하고 반올림하면 올라가는 시각. */
    @TestConfiguration
    static class FixedClock {
        @Bean
        Clock clock() {
            return Clock.fixed(NOW.plusNanos(789), ZoneOffset.UTC);
        }
    }

    @Autowired
    private DonationOrderRepository orders;

    @Autowired
    private DonationSettlementService settlement;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private final String key = "tgen_" + UUID.randomUUID();

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM donation_outbox");
        jdbc.update("DELETE FROM donations");
        jdbc.update("DELETE FROM donation_orders");
    }

    private <T> T inTransaction(Supplier<T> work) {
        return new TransactionTemplate(transactionManager).execute(status -> work.get());
    }

    private UUID pending(String message) {
        UUID orderId = UUID.randomUUID();
        inTransaction(() -> orders.append(DonationOrder.place(orderId, UUID.randomUUID(), 7, DONOR, 9,
                new DonationAmount(5_000), DonationMessage.of(message), NOW, Duration.ofMinutes(30))));
        return orderId;
    }

    private boolean claim(UUID orderId) {
        return inTransaction(() -> orders.claimApproval(orderId, DONOR, key, NOW));
    }

    private UUID approving(String message) {
        UUID orderId = pending(message);
        assertThat(claim(orderId)).isTrue();
        return orderId;
    }

    private void setStatus(UUID orderId, DonationOrderStatus status) {
        jdbc.update("UPDATE donation_orders SET status = ? WHERE order_id = ?", status.name(), orderId);
    }

    private Map<String, Object> row(UUID orderId) {
        return jdbc.queryForMap("SELECT * FROM donation_orders WHERE order_id = ?", orderId);
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }

    private GatewayPayment payment(UUID orderId) {
        return new GatewayPayment(key, orderId.toString(), GatewayPaymentStatus.DONE, 5_000, "KRW", null, null, false);
    }

    // ---- 선점 ----

    @Test
    void claimStoresThePaymentKeyOnce() { // DN-T012
        UUID orderId = pending(null);

        assertThat(claim(orderId)).isTrue();
        assertThat(claim(orderId)).as("두 번째").isFalse();

        assertThat(row(orderId)).containsEntry("status", "APPROVING").containsEntry("payment_key", key);
        assertThat(orders.findByOrderId(orderId).orElseThrow().getPaymentKey()).isEqualTo(key);
    }

    @Test
    void claimNeedsTheOwnerAndAnUnexpiredOrder() { // DN-T010, DN-T042
        UUID orderId = pending(null);

        assertThat(inTransaction(() -> orders.claimApproval(orderId, DONOR + 1, key, NOW))).isFalse();
        assertThat(inTransaction(() -> orders.claimApproval(orderId, DONOR, key, EXPIRES))).isFalse();
        assertThat(row(orderId)).containsEntry("status", "PENDING").containsEntry("payment_key", null);
        assertThat(inTransaction(() -> orders.claimApproval(orderId, DONOR, key, EXPIRES.minusNanos(1_000)))).isTrue();
    }

    @Test
    void readsTheClaimedOrderInTheSameTransaction() {
        UUID orderId = pending(null);

        DonationOrder order = inTransaction(() -> {
            orders.findByOrderIdAndDonor(orderId, DONOR); // 1차 캐시에 PENDING을 올려 둔다
            orders.claimApproval(orderId, DONOR, key, NOW);
            return orders.findByOrderIdAndDonor(orderId, DONOR).orElseThrow();
        });

        assertThat(order.getStatus()).isEqualTo(DonationOrderStatus.APPROVING);
        assertThat(order.getPaymentKey()).isEqualTo(key);
    }

    @Test
    void aPaymentKeyUsedByAnotherOrderIsADuplicateWithoutLeakingIt(CapturedOutput output) { // DN-T044
        approving(null);
        UUID second = pending(null);

        Throwable thrown = catchThrowable(() -> claim(second));

        assertThat(thrown).isInstanceOf(DuplicatePaymentKeyException.class).hasNoCause();
        assertThat(row(second)).containsEntry("status", "PENDING").containsEntry("payment_key", null);
        assertThat(output).doesNotContain(key);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ALTER TABLE donation_orders ADD CONSTRAINT test_reject CHECK (status <> 'APPROVING')",
            "CREATE UNIQUE INDEX test_reject ON donation_orders (status) WHERE status = 'APPROVING'"})
    void otherViolationsAreNotADuplicatePaymentKey(String constraint, CapturedOutput output) { // DN-T044
        UUID first = pending(null);
        UUID second = pending(null);
        jdbc.execute(constraint);
        try {
            Throwable thrown = catchThrowable(() -> {
                claim(first);
                inTransaction(() -> orders.claimApproval(second, DONOR, "second-" + key, NOW));
            });

            assertThat(thrown).isInstanceOf(DataIntegrityViolationException.class);
            // 처리하지 않은 예외는 전역 처리기가 메시지째 로그로 남긴다
            assertThat(thrown).hasStackTraceContaining("DataIntegrityViolationException");
            java.io.StringWriter trace = new java.io.StringWriter();
            thrown.printStackTrace(new java.io.PrintWriter(trace));
            assertThat(trace.toString()).doesNotContain(key);
            assertThat(output).doesNotContain(key);
        } finally {
            jdbc.execute("ALTER TABLE donation_orders DROP CONSTRAINT IF EXISTS test_reject");
            jdbc.execute("DROP INDEX IF EXISTS test_reject");
        }
    }

    // ---- 확정 ----

    @ParameterizedTest
    @EnumSource(value = DonationOrderStatus.class, names = {"APPROVING", "UNKNOWN"})
    void confirmsTheOrderTheDonationAndTheOutboxTogether(DonationOrderStatus from) { // DN-T008, DN-T045
        UUID orderId = approving("응원 \"따옴표\" \\ 😀");
        setStatus(orderId, from);

        DonationOrder settled = settlement.settleApproved(orderId, payment(orderId));

        assertThat(settled.getStatus()).isEqualTo(DonationOrderStatus.COMPLETED);
        assertThat(row(orderId)).containsEntry("status", "COMPLETED").containsEntry("failure_code", null);
        Map<String, Object> donation = jdbc.queryForMap("SELECT * FROM donations");
        assertThat(donation).containsEntry("order_id", row(orderId).get("id")).containsEntry("broadcast_id", 7L)
                .containsEntry("donor_id", DONOR).containsEntry("recipient_id", 9L).containsEntry("amount", 5_000L)
                .containsEntry("message", "응원 \"따옴표\" \\ 😀").containsEntry("canceled_at", null);
        Map<String, Object> outbox = jdbc.queryForMap("SELECT * FROM donation_outbox");
        assertThat(outbox).containsEntry("event_type", "DonationCompletedEvent").containsEntry("payload_version", 1)
                .containsEntry("donation_id", donation.get("id")).containsEntry("status", "PENDING")
                .containsEntry("attempt_count", 0).containsEntry("failure_reason", null).containsEntry("sent_at", null);
        List<String> keys = jdbc.queryForList("SELECT jsonb_object_keys(payload) FROM donation_outbox", String.class);
        assertThat(keys).containsExactlyInAnyOrder("eventId", "donationId", "orderId", "broadcastId", "donorId",
                "recipientId", "amount", "message", "occurredAt");
        Map<String, Object> payload = jdbc.queryForMap("SELECT payload->>'eventId' AS event_id, "
                + "(payload->'donationId')::bigint AS donation_id, payload->>'orderId' AS order_id, "
                + "(payload->'broadcastId')::bigint AS broadcast_id, (payload->'donorId')::bigint AS donor_id, "
                + "(payload->'recipientId')::bigint AS recipient_id, (payload->'amount')::bigint AS amount, "
                + "payload->>'message' AS message FROM donation_outbox");
        assertThat(payload).containsExactlyInAnyOrderEntriesOf(Map.of("event_id", outbox.get("id").toString(),
                "donation_id", donation.get("id"), "order_id", orderId.toString(), "broadcast_id", 7L, "donor_id", DONOR,
                "recipient_id", 9L, "amount", 5_000L, "message", "응원 \"따옴표\" \\ 😀"));
    }

    @Test
    void storedTimestampsAreIdenticalAtDatabasePrecision() { // DN-T045, ④ 조건 3
        UUID orderId = approving(null);

        settlement.settleApproved(orderId, payment(orderId));

        Instant completedAt = jdbc.queryForObject("SELECT completed_at FROM donations", OffsetDateTime.class).toInstant();
        String occurredAt = jdbc.queryForObject("SELECT payload->>'occurredAt' FROM donation_outbox", String.class);
        assertThat(completedAt).isEqualTo(NOW);
        assertThat(Instant.parse(occurredAt)).isEqualTo(completedAt);
        assertThat(jdbc.queryForObject("SELECT d.completed_at = (o.payload->>'occurredAt')::timestamptz "
                + "FROM donations d JOIN donation_outbox o ON o.donation_id = d.id", Boolean.class)).isTrue();
        assertThat(jdbc.queryForObject("SELECT payload->'message' = 'null'::jsonb FROM donation_outbox", Boolean.class))
                .as("메시지가 없으면 null").isTrue();
    }

    @Test
    void repeatingTheSameResultKeepsOneDonation() { // DN-T011
        UUID orderId = approving(null);

        settlement.settleApproved(orderId, payment(orderId));
        assertThat(settlement.settleApproved(orderId, payment(orderId)).getStatus())
                .isEqualTo(DonationOrderStatus.COMPLETED);

        assertThat(count("donations")).isOne();
        assertThat(count("donation_outbox")).isOne();
    }

    @ParameterizedTest
    @ValueSource(strings = {"donations", "donation_outbox"})
    void anyFailureRollsBackTheWholeConfirmation(String table) { // DN-T008
        UUID orderId = approving(null);
        jdbc.execute("ALTER TABLE " + table + " ADD CONSTRAINT test_reject CHECK (id IS NULL)");
        try {
            assertThatThrownBy(() -> settlement.settleApproved(orderId, payment(orderId)))
                    .isInstanceOf(DataAccessException.class);
        } finally {
            jdbc.execute("ALTER TABLE " + table + " DROP CONSTRAINT test_reject");
        }

        assertThat(row(orderId)).containsEntry("status", "APPROVING");
        assertThat(count("donations")).isZero();
        assertThat(count("donation_outbox")).isZero();
    }

    // ---- 거절·불확실·불일치 ----

    @Test
    void rejectionStoresTheCode() { // DN-T013
        UUID orderId = approving(null);

        assertThat(settlement.settleRejected(orderId, "REJECT_CARD_COMPANY").getStatus())
                .isEqualTo(DonationOrderStatus.FAILED);

        assertThat(row(orderId)).containsEntry("status", "FAILED").containsEntry("failure_code", "REJECT_CARD_COMPANY");
        assertThat(count("donations")).isZero();
        assertThat(count("donation_outbox")).isZero();
    }

    @Test
    void uncertaintyBecomesUnknown() { // DN-T014
        UUID orderId = approving(null);

        assertThat(settlement.settleUncertain(orderId).getStatus()).isEqualTo(DonationOrderStatus.UNKNOWN);

        assertThat(row(orderId)).containsEntry("status", "UNKNOWN");
        assertThat(count("donations")).isZero();
    }

    /** 승인 요청의 거절·불확실·불일치는 APPROVING에만 반영한다. */
    @ParameterizedTest
    @EnumSource(value = DonationOrderStatus.class, mode = EnumSource.Mode.EXCLUDE, names = "APPROVING")
    void lateResultsDoNotOverwriteAnotherState(DonationOrderStatus settled) { // DN-T009, DN-T011, ④ 조건 2
        UUID orderId = approving(null);
        setStatus(orderId, settled);

        assertThat(settlement.settleRejected(orderId, "REJECT_CARD_COMPANY").getStatus()).isEqualTo(settled);
        assertThat(settlement.settleUncertain(orderId).getStatus()).isEqualTo(settled);
        assertThat(settlement.settleApproved(orderId, new GatewayPayment(key, orderId.toString(),
                GatewayPaymentStatus.DONE, 4_999, "KRW", null, null, false)).getStatus()).isEqualTo(settled);

        assertThat(row(orderId)).containsEntry("status", settled.name()).containsEntry("failure_code", null);
        assertThat(count("donations")).isZero();
    }

    @ParameterizedTest
    @EnumSource(value = DonationOrderStatus.class, mode = EnumSource.Mode.EXCLUDE, names = {"APPROVING", "UNKNOWN"})
    void approvalDoesNotConfirmFromOtherStates(DonationOrderStatus status) { // DN-D027 (3)
        UUID orderId = approving(null);
        setStatus(orderId, status);

        assertThat(settlement.settleApproved(orderId, payment(orderId)).getStatus()).isEqualTo(status);

        assertThat(count("donations")).isZero();
        assertThat(count("donation_outbox")).isZero();
    }

    @Test
    void writesNeedTheCallersTransaction() {
        UUID orderId = UUID.randomUUID();
        assertThatThrownBy(() -> orders.claimApproval(orderId, DONOR, key, NOW))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> orders.complete(orderId, NOW, NOW)).isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> orders.failApproving(orderId, "X", NOW))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> orders.markApprovingUnknown(orderId, NOW))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    // ---- 스키마 ----

    @Test
    void schemaHasNoSensitivePaymentDataAndKeepsOneRowPerOrder() { // DN-T034
        Map<String, List<String>> columns = jdbc.queryForList("SELECT table_name, column_name FROM "
                + "information_schema.columns WHERE table_name IN ('donations', 'donation_outbox')").stream()
                .collect(Collectors.groupingBy(r -> (String) r.get("table_name"),
                        Collectors.mapping(r -> (String) r.get("column_name"), Collectors.toList())));
        assertThat(columns.get("donations")).containsExactlyInAnyOrder("id", "order_id", "broadcast_id", "donor_id",
                "recipient_id", "amount", "message", "completed_at", "canceled_at");
        assertThat(columns.get("donation_outbox")).containsExactlyInAnyOrder("id", "event_type", "payload_version",
                "donation_id", "payload", "status", "attempt_count", "next_attempt_at", "failure_reason", "created_at",
                "sent_at");

        UUID orderId = approving(null);
        settlement.settleApproved(orderId, payment(orderId));
        assertThatThrownBy(() -> jdbc.update("INSERT INTO donations (order_id, broadcast_id, donor_id, recipient_id, "
                + "amount, completed_at) SELECT order_id, broadcast_id, donor_id, recipient_id, amount, completed_at "
                + "FROM donations")).hasMessageContaining("uk_donations_order_id");
        assertThatThrownBy(() -> jdbc.update("INSERT INTO donation_outbox (id, event_type, payload_version, donation_id, "
                + "payload, status, attempt_count, next_attempt_at, created_at) SELECT gen_random_uuid(), event_type, "
                + "payload_version, donation_id, payload, status, attempt_count, next_attempt_at, created_at "
                + "FROM donation_outbox")).hasMessageContaining("uk_donation_outbox_donation_id");
    }
}
