package com.yhs.livestreaming.donation.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.donation.app.DonationLookupRequestService;
import com.yhs.livestreaming.donation.app.DonationOrderRepository;
import com.yhs.livestreaming.donation.app.DonationReconciliationProperties;
import com.yhs.livestreaming.donation.app.DonationReconciliationService;
import com.yhs.livestreaming.donation.app.DonationSettlementService;
import com.yhs.livestreaming.donation.app.GatewayPayment;
import com.yhs.livestreaming.donation.app.GatewayPaymentStatus;
import com.yhs.livestreaming.donation.app.PaymentApprovalCommand;
import com.yhs.livestreaming.donation.app.PaymentApprovalResult;
import com.yhs.livestreaming.donation.app.PaymentGateway;
import com.yhs.livestreaming.donation.app.PaymentLookupResult;
import com.yhs.livestreaming.donation.domain.DonationOrderStatus;
import com.yhs.livestreaming.global.persistence.GlobalJpaConfig;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** DN-T015~T019·T046~T051·T053·T054: 대사 한 주기를 실제 PostgreSQL에서 본다. PG만 대역이고 시각은 테스트가 옮긴다. */
@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({DonationOrderRepositoryAdapter.class, DonationRepositoryAdapter.class, DonationOutboxRepositoryAdapter.class,
        DonationSettlementService.class, DonationLookupRequestService.class, GlobalJpaConfig.class,
        DonationReconciliationPersistenceTest.ClockConfig.class})
@Testcontainers
@ExtendWith(OutputCaptureExtension.class)
class DonationReconciliationPersistenceTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private static final Instant NOW = Instant.parse("2026-12-25T00:00:00.123456Z");
    private static final Duration DAY = Duration.ofDays(1);
    private static final String LAST_LOOKUP_FAILED = "마지막 자동 조회";
    private static final String LOOKUP_STOPPED = "자동 조회를 멈춘다";
    private static final String SIXTY_FOUR_CHARACTERS = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    static class MovableClock extends Clock {
        private volatile Instant now = NOW;

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    @TestConfiguration
    static class ClockConfig {
        @Bean
        MovableClock clock() {
            return new MovableClock();
        }
    }

    /** 결제 조회 대역. 부를 때마다 DB 트랜잭션이 없는지 함께 본다(DN-D031 (3)). */
    private final class Gateway implements PaymentGateway {
        private final List<String> lookups = new ArrayList<>();
        private Function<String, PaymentLookupResult> behavior = key -> new PaymentLookupResult.Uncertain("404");

        @Override
        public PaymentApprovalResult approve(PaymentApprovalCommand command) {
            throw new AssertionError("대사는 승인을 호출하지 않는다");
        }

        @Override
        public PaymentLookupResult findPayment(String paymentKey) {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).as("PG 조회 중 트랜잭션").isFalse();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM pg_stat_activity WHERE datname = current_database() "
                    + "AND state LIKE 'idle in transaction%'", Integer.class)).as("열린 DB 트랜잭션").isZero();
            lookups.add(paymentKey);
            return behavior.apply(paymentKey);
        }

        @Override
        public Duration maxApprovalTime() {
            return Duration.ofSeconds(63);
        }
    }

    private record Order(UUID id, String key) {
    }

    @Autowired
    private DonationOrderRepository orders;

    @Autowired
    private DonationSettlementService settlement;

    @Autowired
    private DonationLookupRequestService requests;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private MovableClock clock;

    private final Gateway gateway = new Gateway();

    @BeforeEach
    void resetClock() {
        clock.now = NOW;
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM donation_outbox");
        jdbc.update("DELETE FROM donations");
        jdbc.update("DELETE FROM donation_orders");
    }

    // ---- 도우미 ----

    private void reconcile() {
        reconcile(50);
    }

    /** 부를 때마다 새로 만든다. 재시작처럼 메모리 상태가 이어지지 않는다(DN-T016). */
    private void reconcile(int batchSize) {
        reconcile(batchSize, transactionManager);
    }

    private void reconcile(int batchSize, PlatformTransactionManager transactions) {
        new DonationReconciliationService(orders, settlement, requests, gateway,
                new DonationReconciliationProperties(null, null, batchSize), transactions, clock).reconcile();
    }

    /** 커밋 직전과 직후에 끼어든다. 프로세스 종료나 커밋이 늦어진 상황을 만든다. */
    private PlatformTransactionManager committing(Runnable before, Runnable after) {
        return new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                return transactionManager.getTransaction(definition);
            }

            @Override
            public void commit(TransactionStatus status) {
                try {
                    before.run();
                } catch (ProcessDied died) {
                    transactionManager.rollback(status); // 연결이 끊긴 트랜잭션은 DB가 되돌린다
                    throw died;
                }
                transactionManager.commit(status);
                after.run();
            }

            @Override
            public void rollback(TransactionStatus status) {
                transactionManager.rollback(status);
            }
        };
    }

    private static OffsetDateTime at(Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }

    private Order insert(String status, Instant updatedAt, Instant expiresAt, Instant unknownSince, Instant nextLookupAt) {
        UUID orderId = UUID.randomUUID();
        String key = status.equals("PENDING") ? null : "tgen_" + UUID.randomUUID();
        jdbc.update("INSERT INTO donation_orders (order_id, client_request_id, broadcast_id, donor_id, recipient_id, "
                + "amount, status, payment_key, expires_at, created_at, updated_at, unknown_since, next_lookup_at) "
                + "VALUES (?, ?, 7, 42, 9, 5000, ?, ?, ?, ?, ?, ?, ?)", orderId, UUID.randomUUID(), status, key,
                at(expiresAt), at(NOW), at(updatedAt), at(unknownSince), at(nextLookupAt));
        return new Order(orderId, key);
    }

    private Order pending(Instant expiresAt) {
        return insert("PENDING", NOW, expiresAt, null, null);
    }

    private Order approving(Instant claimedAt) {
        return insert("APPROVING", claimedAt, NOW.plus(DAY), null, null);
    }

    private Order unknown() {
        return unknownDueAt(NOW);
    }

    private Order unknownDueAt(Instant due) {
        return insert("UNKNOWN", NOW, NOW.plus(DAY), NOW, due);
    }

    private Order completed() {
        return completedAt(NOW.minus(DAY), NOW);
    }

    private Order completedAt(Instant completedAt, Instant due) {
        Order order = insert("COMPLETED", completedAt, NOW.plus(DAY), null, due);
        jdbc.update("INSERT INTO donations (order_id, broadcast_id, donor_id, recipient_id, amount, completed_at) "
                + "SELECT id, 7, 42, 9, 5000, ? FROM donation_orders WHERE order_id = ?", at(completedAt), order.id());
        return order;
    }

    private Order in(DonationOrderStatus status) {
        return status == DonationOrderStatus.COMPLETED ? completed() : unknown();
    }

    private Map<String, Object> row(Order order) {
        return jdbc.queryForMap("SELECT * FROM donation_orders WHERE order_id = ?", order.id());
    }

    private Instant time(Order order, String column) {
        OffsetDateTime value = jdbc.queryForObject("SELECT " + column + " FROM donation_orders WHERE order_id = ?",
                OffsetDateTime.class, order.id());
        return value == null ? null : value.toInstant();
    }

    private void assertStatus(Order order, String status) {
        assertThat(row(order)).containsEntry("status", status);
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }

    private static GatewayPayment payment(Order order, GatewayPaymentStatus status, Long balance) {
        return new GatewayPayment(order.key(), order.id().toString(), status, 5_000, "KRW", balance, NOW, true);
    }

    private static GatewayPayment canceled(Order order) {
        return payment(order, GatewayPaymentStatus.CANCELED, 0L);
    }

    private static GatewayPayment partiallyCanceled(Order order) {
        return payment(order, GatewayPaymentStatus.PARTIAL_CANCELED, 3_000L);
    }

    private static GatewayPayment done(Order order) {
        return payment(order, GatewayPaymentStatus.DONE, 5_000L);
    }

    private void lookupReturns(GatewayPayment payment) {
        gateway.behavior = key -> new PaymentLookupResult.Found(payment);
    }

    private static int errors(CapturedOutput output, String message, Order order) {
        return (int) output.getAll().lines()
                .filter(line -> line.contains("ERROR") && line.contains(message) && line.contains(order.id().toString())).count();
    }

    // ---- 만료·고착 ----

    @Test
    void expiredPendingOrdersAreClosedWithoutCallingTheGateway() { // DN-T017
        Order expired = pending(NOW);
        Order valid = pending(NOW.plusMillis(1));

        reconcile();

        assertStatus(expired, "EXPIRED");
        assertStatus(valid, "PENDING");
        assertThat(gateway.lookups).isEmpty();
    }

    @Test
    void onlyApprovalsOlderThanTheStuckTimeBecomeUnknown() { // DN-T015
        Order stuck = approving(NOW.minus(Duration.ofMinutes(2)));
        Order running = approving(NOW.minus(Duration.ofMinutes(2)).plusMillis(1));

        reconcile();

        assertStatus(stuck, "UNKNOWN");
        assertThat(time(stuck, "unknown_since")).isEqualTo(NOW);
        assertStatus(running, "APPROVING");
        assertThat(gateway.lookups).as("바뀐 주기에 바로 조회한다").containsExactly(stuck.key());
    }

    @Test
    void anApprovalWhoseResultWasNotStoredIsConfirmedOnce() { // DN-T015, DN-T016
        Order order = approving(NOW.minus(Duration.ofMinutes(3)));
        lookupReturns(done(order));

        reconcile();
        reconcile();

        assertStatus(order, "COMPLETED");
        assertThat(count("donations")).isOne();
        assertThat(count("donation_outbox")).isOne();
    }

    @Test
    void eachTaskIsLimitedToTheBatchSizeAndContinuesInTheNextCycle() { // DN-T051
        List<Order> expired = Stream.generate(() -> pending(NOW)).limit(3).toList();
        List<Order> stuck = Stream.generate(() -> approving(NOW.minus(DAY))).limit(3).toList();

        reconcile(2);
        assertThat(expired).filteredOn(o -> row(o).get("status").equals("EXPIRED")).hasSize(2);
        assertThat(stuck).filteredOn(o -> row(o).get("status").equals("UNKNOWN")).hasSize(2);
        assertThat(gateway.lookups).hasSize(2);

        reconcile(2);
        assertThat(expired).allSatisfy(o -> assertStatus(o, "EXPIRED"));
        assertThat(stuck).allSatisfy(o -> assertStatus(o, "UNKNOWN"));
    }

    // ---- UNKNOWN 조회 판정 ----

    @ParameterizedTest
    @EnumSource(value = GatewayPaymentStatus.class, names = {"ABORTED", "EXPIRED"})
    void aPaymentThatWasNeverApprovedFailsTheUnknownOrder(GatewayPaymentStatus status) { // DN-T046
        Order order = unknown();
        lookupReturns(payment(order, status, 5_000L));

        reconcile();

        assertThat(row(order)).containsEntry("status", "FAILED").containsEntry("lookup_failure_status", status.name())
                .containsEntry("failure_code", null).containsEntry("next_lookup_at", null);
        assertThat(count("donations")).isZero();
    }

    @Test
    void aFullyCanceledUnknownOrderIsRefundedWithoutADonation() { // DN-T018
        Order order = unknown();
        lookupReturns(canceled(order));

        reconcile();

        assertThat(row(order)).containsEntry("status", "REFUNDED").containsEntry("next_lookup_at", null);
        assertThat(count("donations")).isZero();
        assertThat(count("donation_outbox")).isZero();
    }

    static Stream<Function<Order, GatewayPayment>> insufficientForUnknown() {
        return Stream.of(
                o -> payment(o, GatewayPaymentStatus.READY, 5_000L),
                o -> payment(o, GatewayPaymentStatus.IN_PROGRESS, 5_000L),
                o -> payment(o, GatewayPaymentStatus.WAITING_FOR_DEPOSIT, 5_000L),
                // 잔액이 상태와 모순되거나 없다
                o -> payment(o, GatewayPaymentStatus.DONE, 4_000L),
                o -> payment(o, GatewayPaymentStatus.DONE, null),
                o -> payment(o, GatewayPaymentStatus.CANCELED, 1L),
                o -> payment(o, GatewayPaymentStatus.CANCELED, null),
                o -> payment(o, GatewayPaymentStatus.PARTIAL_CANCELED, 5_000L),
                o -> payment(o, GatewayPaymentStatus.PARTIAL_CANCELED, null),
                // 승인 시각이나 확인된 결제수단이 없다
                o -> new GatewayPayment(o.key(), o.id().toString(), GatewayPaymentStatus.CANCELED, 5_000, "KRW", 0L,
                        null, true),
                o -> new GatewayPayment(o.key(), o.id().toString(), GatewayPaymentStatus.CANCELED, 5_000, "KRW", 0L,
                        NOW, false),
                o -> new GatewayPayment(o.key(), o.id().toString(), GatewayPaymentStatus.PARTIAL_CANCELED, 5_000, "KRW",
                        0L, null, true),
                o -> new GatewayPayment(o.key(), o.id().toString(), GatewayPaymentStatus.PARTIAL_CANCELED, 5_000, "KRW",
                        0L, NOW, false));
    }

    @ParameterizedTest
    @MethodSource("insufficientForUnknown")
    void insufficientOrContradictoryResultsKeepTheOrderUnknown(Function<Order, GatewayPayment> result) { // DN-T046, T018
        Order order = unknown();
        lookupReturns(result.apply(order));

        reconcile();

        assertThat(row(order)).containsEntry("status", "UNKNOWN").containsEntry("partial_canceled_at", null)
                .containsEntry("lookup_failure_status", null);
        assertThat(count("donations")).isZero();
    }

    static Stream<Function<GatewayPayment, GatewayPayment>> mismatches() {
        return Stream.of(
                p -> new GatewayPayment("other-key", p.orderId(), p.status(), 5_000, "KRW", p.balanceAmount(), NOW, true),
                p -> new GatewayPayment(p.paymentKey(), UUID.randomUUID().toString(), p.status(), 5_000, "KRW",
                        p.balanceAmount(), NOW, true),
                p -> new GatewayPayment(p.paymentKey(), p.orderId(), p.status(), 5_001, "KRW", p.balanceAmount(), NOW,
                        true),
                p -> new GatewayPayment(p.paymentKey(), p.orderId(), p.status(), 5_000, "USD", p.balanceAmount(), NOW,
                        true));
    }

    /** 확정뿐 아니라 실패·취소 판정에도 네 값이 모두 맞아야 한다. */
    @ParameterizedTest
    @MethodSource("mismatches")
    void aPaymentOfAnotherOrderDecidesNothing(Function<GatewayPayment, GatewayPayment> change, CapturedOutput output) { // DN-T046, DN-T047
        for (DonationOrderStatus status : List.of(DonationOrderStatus.UNKNOWN, DonationOrderStatus.COMPLETED)) {
            for (Function<Order, GatewayPayment> result : List.<Function<Order, GatewayPayment>>of(
                    DonationReconciliationPersistenceTest::done, DonationReconciliationPersistenceTest::canceled,
                    DonationReconciliationPersistenceTest::partiallyCanceled,
                    o -> payment(o, GatewayPaymentStatus.ABORTED, 5_000L))) {
                Order order = in(status);
                lookupReturns(change.apply(result.apply(order)));

                reconcile();

                assertThat(row(order)).containsEntry("status", status.name()).containsEntry("partial_canceled_at", null);
                assertThat(output).doesNotContain(order.key()).doesNotContain("other-key");
                cleanUp();
            }
        }
    }

    // ---- COMPLETED 보호와 취소 감지 ----

    static Stream<Function<Order, PaymentLookupResult>> notACancellation() {
        return Stream.<Function<Order, PaymentLookupResult>>of(
                o -> new PaymentLookupResult.Uncertain("404"),
                o -> new PaymentLookupResult.Unavailable("timeout"),
                o -> new PaymentLookupResult.Found(done(o)),
                o -> new PaymentLookupResult.Found(payment(o, GatewayPaymentStatus.READY, 5_000L)),
                o -> new PaymentLookupResult.Found(payment(o, GatewayPaymentStatus.IN_PROGRESS, 5_000L)),
                o -> new PaymentLookupResult.Found(payment(o, GatewayPaymentStatus.WAITING_FOR_DEPOSIT, 5_000L)),
                o -> new PaymentLookupResult.Found(payment(o, GatewayPaymentStatus.ABORTED, 0L)),
                o -> new PaymentLookupResult.Found(payment(o, GatewayPaymentStatus.EXPIRED, 0L)),
                o -> new PaymentLookupResult.Found(payment(o, GatewayPaymentStatus.CANCELED, 1L)),
                o -> new PaymentLookupResult.Found(payment(o, GatewayPaymentStatus.CANCELED, null)),
                o -> new PaymentLookupResult.Found(payment(o, GatewayPaymentStatus.PARTIAL_CANCELED, 5_000L)),
                o -> new PaymentLookupResult.Found(payment(o, GatewayPaymentStatus.PARTIAL_CANCELED, null)));
    }

    @ParameterizedTest
    @MethodSource("notACancellation")
    void aCompletedOrderChangesOnlyOnAProvenCancellation(Function<Order, PaymentLookupResult> result) { // DN-T047
        Order order = completed();
        PaymentLookupResult lookup = result.apply(order);
        gateway.behavior = key -> lookup;

        reconcile();

        assertThat(gateway.lookups).containsExactly(order.key());
        assertThat(row(order)).containsEntry("status", "COMPLETED").containsEntry("partial_canceled_at", null)
                .containsEntry("lookup_failure_status", null);
        assertThat(jdbc.queryForMap("SELECT * FROM donations")).containsEntry("canceled_at", null);
        assertThat(count("donation_outbox")).isZero();
    }

    /** 서버의 확정 기록이 승인 근거라 승인 시각·결제수단을 요구하지 않는다(DN-D034 (3)). */
    @ParameterizedTest
    @EnumSource(value = GatewayPaymentStatus.class, names = {"CANCELED", "PARTIAL_CANCELED"})
    void aFullyCanceledDonationIsRefundedAndKept(GatewayPaymentStatus status) { // DN-T018, DN-T053
        Order order = completed();
        lookupReturns(new GatewayPayment(order.key(), order.id().toString(), status, 5_000, "KRW", 0L, null, false));

        reconcile();

        assertThat(row(order)).containsEntry("status", "REFUNDED").containsEntry("next_lookup_at", null);
        assertThat(jdbc.queryForObject("SELECT canceled_at FROM donations", OffsetDateTime.class).toInstant())
                .isEqualTo(NOW);
    }

    @ParameterizedTest
    @EnumSource(value = DonationOrderStatus.class, names = {"UNKNOWN", "COMPLETED"})
    void aPartialCancellationKeepsTheStatusAndItsFirstDetection(DonationOrderStatus status, CapturedOutput output) { // DN-T019
        Order order = in(status);
        lookupReturns(partiallyCanceled(order));
        reconcile();
        clock.now = NOW.plus(DAY);
        reconcile();

        assertThat(gateway.lookups).hasSize(2);
        assertStatus(order, status.name());
        assertThat(time(order, "partial_canceled_at")).isEqualTo(NOW);
        assertThat(errors(output, "부분 취소", order)).as("부분 취소 ERROR").isOne();

        lookupReturns(canceled(order));
        clock.now = NOW.plus(DAY.multipliedBy(2));
        reconcile();
        assertStatus(order, "REFUNDED");
        assertThat(time(order, "partial_canceled_at")).isEqualTo(NOW);
        assertThat(output).doesNotContain(order.key());
    }

    /**
     * 한 번에 취소하면 CANCELED, 나눠서 모두 취소하면 PARTIAL_CANCELED로 온다. 잔액이 0이면 둘은 같은 전액 취소이고, 앞서 부분 취소를
     * 감지했는지와 관계없다(DN-D037).
     */
    @ParameterizedTest
    @CsvSource({"UNKNOWN,CANCELED,false", "UNKNOWN,CANCELED,true", "UNKNOWN,PARTIAL_CANCELED,false",
            "UNKNOWN,PARTIAL_CANCELED,true", "COMPLETED,CANCELED,false", "COMPLETED,CANCELED,true",
            "COMPLETED,PARTIAL_CANCELED,false", "COMPLETED,PARTIAL_CANCELED,true"})
    void anEmptyBalanceIsAFullCancellation(DonationOrderStatus status, GatewayPaymentStatus paymentStatus,
                                           boolean detectedBefore, CapturedOutput output) { // DN-T053
        Order order = in(status);
        if (detectedBefore) {
            lookupReturns(partiallyCanceled(order));
            reconcile();
        }
        clock.now = NOW.plus(Duration.ofHours(25));
        lookupReturns(payment(order, paymentStatus, 0L));

        reconcile();
        settlement.settleApproved(order.id(), done(order)); // 늦게 도착한 승인 응답

        assertThat(row(order)).containsEntry("status", "REFUNDED").containsEntry("next_lookup_at", null);
        assertThat(time(order, "partial_canceled_at")).isEqualTo(detectedBefore ? NOW : null);
        assertThat(errors(output, "부분 취소", order)).isEqualTo(detectedBefore ? 1 : 0);
        assertThat(count("donation_outbox")).isZero();
        if (status == DonationOrderStatus.COMPLETED) {
            assertThat(jdbc.queryForObject("SELECT canceled_at FROM donations", OffsetDateTime.class).toInstant())
                    .isEqualTo(clock.now);
        } else {
            assertThat(count("donations")).isZero();
        }
    }

    @Test
    void aPartiallyCanceledUnknownOrderIsNeitherConfirmedNorFailed() { // DN-T019, DN-T048
        Order order = unknown();
        lookupReturns(partiallyCanceled(order));
        reconcile();

        settlement.settleApproved(order.id(), done(order)); // 늦게 도착한 승인 응답
        settlement.settleLookup(order.id(), done(order));
        settlement.settleLookup(order.id(), payment(order, GatewayPaymentStatus.ABORTED, 5_000L));

        assertThat(row(order)).containsEntry("status", "UNKNOWN").containsEntry("lookup_failure_status", null);
        assertThat(count("donations")).isZero();
        assertThat(count("donation_outbox")).isZero();
    }

    // ---- 도착 순서 ----

    @Test
    void aCancellationSeenWhileTheApprovalWasBeingConfirmedIsNotLost() { // DN-T048
        Order order = unknown();
        gateway.behavior = key -> {
            settlement.settleApproved(order.id(), done(order)); // 조회 응답을 기다리는 동안 승인 요청이 먼저 끝난다
            return new PaymentLookupResult.Found(canceled(order));
        };

        reconcile();

        assertStatus(order, "REFUNDED");
        assertThat(jdbc.queryForObject("SELECT canceled_at FROM donations", OffsetDateTime.class)).isNotNull();
        assertThat(count("donation_outbox")).isOne();
    }

    @Test
    void aPartialCancellationSeenWhileTheApprovalWasBeingConfirmedIsNotLost() { // DN-T048
        Order order = unknown();
        gateway.behavior = key -> {
            settlement.settleApproved(order.id(), done(order));
            return new PaymentLookupResult.Found(partiallyCanceled(order));
        };

        reconcile();

        assertStatus(order, "COMPLETED");
        assertThat(time(order, "partial_canceled_at")).isEqualTo(NOW);
        assertThat(count("donations")).isOne();
    }

    @Test
    void aLateApprovalDoesNotUndoARefund() { // DN-T048
        Order order = unknown();
        lookupReturns(canceled(order));
        reconcile();

        settlement.settleApproved(order.id(), done(order));
        settlement.settleUncertain(order.id());
        settlement.settleRejected(order.id(), "REJECT_CARD_COMPANY");

        assertThat(row(order)).containsEntry("status", "REFUNDED").containsEntry("failure_code", null);
        assertThat(count("donations")).isZero();
    }

    @Test
    void bothConfirmingAtOnceKeepOneDonation() { // DN-T048
        Order order = unknown();
        gateway.behavior = key -> {
            settlement.settleApproved(order.id(), done(order));
            return new PaymentLookupResult.Found(done(order));
        };

        reconcile();

        assertStatus(order, "COMPLETED");
        assertThat(count("donations")).isOne();
        assertThat(count("donation_outbox")).isOne();
    }

    // ---- 일정 ----

    @Test
    void theLookupIntervalDoublesAndSurvivesRestarts() { // DN-T049
        Order order = unknown();
        List<Long> delays = new ArrayList<>();
        for (int i = 0; i < 15; i++) {
            reconcile();
            Instant next = time(order, "next_lookup_at");
            delays.add(Duration.between(clock.now, next).toSeconds());
            clock.now = next.minusMillis(1);
            reconcile();
            clock.now = next;
        }

        assertThat(gateway.lookups).as("때가 되기 전에는 조회하지 않는다").hasSize(15);
        assertThat(delays).containsExactly(30L, 60L, 120L, 240L, 480L, 960L, 1_920L, 3_840L, 7_680L, 15_360L, 30_720L,
                61_440L, 86_400L, 86_400L, 86_400L);
        assertThat(time(order, "unknown_since")).isEqualTo(NOW);
        assertStatus(order, "UNKNOWN");
    }

    @Test
    void anUnresolvedOrderIsReportedOnceADayAfterItBecameUnknown(CapturedOutput output) { // DN-T049
        Order order = unknown();
        gateway.behavior = key -> new PaymentLookupResult.Unavailable("timeout"); // 장애 중에도 기록한다
        clock.now = NOW.plus(DAY).minusMillis(1);
        reconcile();
        assertThat(errors(output, "24시간 넘게", order)).isZero();

        for (int i = 0; i < 3; i++) {
            clock.now = NOW.plus(DAY.multipliedBy(i + 1));
            reconcile();
        }

        assertThat(errors(output, "24시간 넘게", order)).isOne();
        assertThat(time(order, "unresolved_logged_at")).isEqualTo(NOW.plus(DAY));
    }

    /** 표시를 커밋하는 앞뒤에서 서버가 꺼져도 로그는 빠지지 않는다. 커밋 전에 꺼지면 한 번 더 남는다(DN-D039). */
    @ParameterizedTest
    @CsvSource({"true, 2", "false, 1"})
    void aShutdownAroundTheMarkNeverLosesTheUnresolvedReport(boolean beforeCommit, int reports, CapturedOutput output) {
        Order order = unknownDueAt(NOW.plus(DAY.multipliedBy(9))); // DN-T049
        clock.now = NOW.plus(DAY);
        int[] commits = {0};
        Runnable dieAtTheMark = () -> {
            if (++commits[0] == 3) { // 만료, 고착, 장기 미해결 순서(DN-D031 (2))
                throw new ProcessDied();
            }
        };
        assertThatThrownBy(() -> reconcile(50, beforeCommit ? committing(dieAtTheMark, () -> { })
                : committing(() -> { }, dieAtTheMark))).isInstanceOf(ProcessDied.class);
        assertThat(time(order, "unresolved_logged_at")).isEqualTo(beforeCommit ? null : clock.now);

        reconcile();
        reconcile();

        assertThat(errors(output, "24시간 넘게", order)).isEqualTo(reports);
        assertThat(time(order, "unresolved_logged_at")).isEqualTo(clock.now);
    }

    // ---- 다른 주문의 결제(DN-D041) ----

    private static GatewayPayment withOrderId(Order order, String orderId) {
        return new GatewayPayment(order.key(), orderId, GatewayPaymentStatus.DONE, 5_000, "KRW", 5_000L, NOW, true);
    }

    @ParameterizedTest
    @ValueSource(strings = {"5a0f6a0e-6f0c-4b57-9d5b-0c5d1b0a7e11", "abc=12", "Order_No-1=", SIXTY_FOUR_CHARACTERS})
    void anotherOrdersPaymentStopsTheLookupButKeepsTheOrder(String otherOrderId, CapturedOutput output) { // DN-T055
        Order order = unknown();
        lookupReturns(withOrderId(order, otherOrderId));

        for (int day = 0; day < 4; day++) {
            clock.now = NOW.plus(DAY.multipliedBy(day));
            reconcile();
        }

        assertThat(gateway.lookups).containsExactly(order.key());
        assertThat(row(order)).containsEntry("status", "UNKNOWN").containsEntry("payment_key", order.key())
                .containsEntry("next_lookup_at", null);
        assertThat(time(order, "unknown_since")).isEqualTo(NOW);
        assertThat(count("donations")).isZero();
        assertThat(errors(output, LOOKUP_STOPPED, order)).isOne();
        assertThat(errors(output, "24시간 넘게", order)).as("장기 미해결 알림은 유지한다").isOne();
        assertThat(output).doesNotContain(order.key()).doesNotContain(otherOrderId);
    }

    static Stream<Function<Order, PaymentLookupResult>> notProvenToBeAnotherOrders() {
        return Stream.concat(
                Stream.of("ab=12", SIXTY_FOUR_CHARACTERS + "0", "주문번호-1234", "order 1234", "")
                        .map(orderId -> o -> new PaymentLookupResult.Found(withOrderId(o, orderId))),
                Stream.<Function<Order, PaymentLookupResult>>of(
                        o -> new PaymentLookupResult.Found(withOrderId(o, o.id().toString().toUpperCase())),
                        o -> new PaymentLookupResult.Found(new GatewayPayment("other-key", UUID.randomUUID().toString(),
                                GatewayPaymentStatus.DONE, 5_000, "KRW", 5_000L, NOW, true)),
                        o -> new PaymentLookupResult.Found(new GatewayPayment(o.key(), o.id().toString(),
                                GatewayPaymentStatus.DONE, 5_001, "KRW", 5_001L, NOW, true)),
                        o -> new PaymentLookupResult.Found(new GatewayPayment(o.key(), o.id().toString(),
                                GatewayPaymentStatus.DONE, 5_000, "USD", 5_000L, NOW, true)),
                        o -> new PaymentLookupResult.Uncertain("status=404"),
                        o -> new PaymentLookupResult.Unavailable("timeout")));
    }

    @ParameterizedTest
    @MethodSource("notProvenToBeAnotherOrders")
    void theLookupContinuesUnlessThePaymentIsProvenToBeAnotherOrders(Function<Order, PaymentLookupResult> result,
                                                                     CapturedOutput output) { // DN-T055
        Order order = unknown();
        gateway.behavior = key -> result.apply(order);

        reconcile();

        assertStatus(order, "UNKNOWN");
        assertThat(time(order, "next_lookup_at")).isEqualTo(NOW.plusSeconds(30));
        assertThat(errors(output, LOOKUP_STOPPED, order)).isZero();
    }

    /** 확정된 거래는 확정할 때 이미 주문과 대조했으므로 이 규칙을 적용하지 않는다. */
    @Test
    void aCompletedOrderKeepsItsScheduleWhenThePaymentDiffers() { // DN-T055
        Order order = completed();
        lookupReturns(withOrderId(order, UUID.randomUUID().toString()));

        reconcile();

        assertStatus(order, "COMPLETED");
        assertThat(time(order, "next_lookup_at")).isEqualTo(NOW.plus(DAY));
    }

    /** 대상을 고른 뒤나 조회하는 도중에 다른 경로가 조회를 멈춰도, 대사가 일정을 되살리지 않는다. */
    @Test
    void aLookupStoppedAfterSelectionIsNotScheduledAgain() { // DN-T055
        Order looking = unknownDueAt(NOW.minusSeconds(1));
        Order waiting = unknown();
        gateway.behavior = key -> {
            settlement.settleLookup(looking.id(), withOrderId(looking, UUID.randomUUID().toString()));
            settlement.settleLookup(waiting.id(), withOrderId(waiting, UUID.randomUUID().toString()));
            return new PaymentLookupResult.Uncertain("status=404");
        };

        reconcile();
        clock.now = NOW.plus(DAY);
        reconcile();

        assertThat(gateway.lookups).containsExactly(looking.key());
        assertThat(time(looking, "next_lookup_at")).isNull();
        assertThat(time(waiting, "next_lookup_at")).isNull();
        assertStatus(waiting, "UNKNOWN");
    }

    /** UNKNOWN에서 두 컬럼의 조합이 뜻하는 것(DN-D041 (3)): 재조회 중, 의도한 중단, 구버전이 남긴 누락. */
    @ParameterizedTest
    @CsvSource({"true, true, 1, 1", "true, false, 0, 1", "false, false, 0, 0", "false, true, 1, 0"})
    void unknownSinceAndNextLookupTellTheOrdersApart(boolean since, boolean next, int lookups, int reports,
                                                     CapturedOutput output) { // DN-T055
        Order order = insert("UNKNOWN", NOW, NOW.plus(DAY), since ? NOW : null, next ? NOW : null);
        clock.now = NOW.plus(DAY);

        reconcile();

        assertThat(gateway.lookups).hasSize(lookups);
        assertThat(errors(output, "24시간 넘게", order)).isEqualTo(reports);
    }

    /** 정상 승인과 대사 복구가 같은 일정을 쓰고, UNKNOWN 때의 횟수를 물려받지 않는다(DN-D034 (4)). */
    @Test
    void bothWaysOfCompletingStartTheSameCancellationSchedule() { // DN-T050
        Order approved = approving(NOW);
        settlement.settleApproved(approved.id(), done(approved));
        Order recovered = unknown();
        jdbc.update("UPDATE donation_orders SET lookup_count = 20 WHERE order_id = ?", recovered.id());
        lookupReturns(done(recovered));
        reconcile();

        for (Order order : List.of(approved, recovered)) {
            assertThat(row(order)).containsEntry("status", "COMPLETED").containsEntry("lookup_count", 0);
            assertThat(time(order, "next_lookup_at")).isEqualTo(NOW.plus(DAY));
        }
    }

    @Test
    void completedOrdersAreCheckedDailyUntilThirtyDays() { // DN-T050
        Order recent = completedAt(NOW.minus(DAY.multipliedBy(28)), NOW);
        Order last = completedAt(NOW.minus(DAY.multipliedBy(30)), NOW);
        Order tooOld = completedAt(NOW.minus(DAY.multipliedBy(30)).minusMillis(1), NOW); // 서버가 꺼져 있던 동안 지남

        reconcile();

        assertThat(gateway.lookups).containsExactlyInAnyOrder(recent.key(), last.key());
        assertThat(time(recent, "next_lookup_at")).isEqualTo(NOW.plus(DAY));
        assertThat(time(last, "next_lookup_at")).isNull();
        assertThat(time(tooOld, "next_lookup_at")).isNull();
        assertStatus(tooOld, "COMPLETED");
    }

    private enum Failure { SHUTDOWN, OUTAGE, UNCERTAIN, NOT_STORED }

    /** 전액 취소된 거래를 조회하다 실패한다. SHUTDOWN은 일정을 저장한 뒤 조회하는 도중 프로세스가 끝난 상황이다. */
    private void reconcileFailing(Failure failure, Order order) {
        gateway.behavior = key -> switch (failure) {
            case SHUTDOWN -> throw new ProcessDied();
            case OUTAGE -> new PaymentLookupResult.Unavailable("status=503");
            case UNCERTAIN -> new PaymentLookupResult.Uncertain("status=404");
            case NOT_STORED -> new PaymentLookupResult.Found(canceled(order));
        };
        if (failure == Failure.SHUTDOWN) {
            assertThatThrownBy(this::reconcile).isInstanceOf(ProcessDied.class);
            return;
        }
        if (failure != Failure.NOT_STORED) {
            reconcile();
            return;
        }
        jdbc.execute("CREATE FUNCTION test_reject() RETURNS trigger LANGUAGE plpgsql AS "
                + "$$ BEGIN RAISE EXCEPTION 'no'; END $$");
        jdbc.execute("CREATE TRIGGER test_reject BEFORE UPDATE ON donations FOR EACH ROW EXECUTE FUNCTION test_reject()");
        try {
            reconcile();
        } finally {
            jdbc.execute("DROP TRIGGER test_reject ON donations");
            jdbc.execute("DROP FUNCTION test_reject()");
        }
    }

    private static final class ProcessDied extends Error {
    }

    @ParameterizedTest
    @EnumSource(Failure.class)
    void aFailedLookupInTheLastHourIsRetried(Failure failure, CapturedOutput output) { // DN-T054
        Order order = completedAt(NOW.minus(DAY.multipliedBy(30)).plus(Duration.ofHours(1)), NOW);

        reconcileFailing(failure, order);

        assertStatus(order, "COMPLETED");
        assertThat(time(order, "next_lookup_at")).isEqualTo(NOW.plus(Duration.ofMinutes(15)));
        assertThat(errors(output, LAST_LOOKUP_FAILED, order)).as("아직 마지막이 아니다").isZero();

        clock.now = NOW.plus(Duration.ofMinutes(15));
        lookupReturns(canceled(order));
        reconcile();
        assertStatus(order, "REFUNDED");
        assertThat(count("donations WHERE canceled_at IS NOT NULL")).isEqualTo(1);
    }

    /** 다음 조회가 기한에 닿으면 이번이 마지막이다. 프로세스가 끝난 경우에는 로그를 남길 수 없다(DN-D038의 한계). */
    @ParameterizedTest
    @EnumSource(Failure.class)
    void aFailedLastLookupIsReportedOnceAndNotRepeated(Failure failure, CapturedOutput output) { // DN-T054
        Order order = completedAt(NOW.minus(DAY.multipliedBy(30)).plus(Duration.ofMinutes(15)), NOW);

        reconcileFailing(failure, order);
        gateway.lookups.clear();
        clock.now = NOW.plus(DAY);
        reconcile();

        assertThat(gateway.lookups).isEmpty();
        assertStatus(order, "COMPLETED");
        assertThat(time(order, "next_lookup_at")).isNull();
        assertThat(errors(output, LAST_LOOKUP_FAILED, order)).isEqualTo(failure == Failure.SHUTDOWN ? 0 : 1);
        assertThat(output).doesNotContain(order.key());
    }

    @Test
    void theLastLookupIsReportedOnlyWhenItDidNotHappen(CapturedOutput output) { // DN-T054
        Order succeeded = completedAt(NOW.minus(DAY.multipliedBy(30)), NOW);
        Order missed = completedAt(NOW.minus(DAY.multipliedBy(30)).minusMillis(1), NOW);
        lookupReturns(done(succeeded));

        reconcile();

        assertThat(gateway.lookups).containsExactly(succeeded.key());
        assertThat(errors(output, LAST_LOOKUP_FAILED, succeeded)).isZero();
        assertThat(errors(output, LAST_LOOKUP_FAILED, missed)).isEqualTo(1);
    }

    /** 일정을 저장하는 동안 기한이 지나면, 다음 일정을 잡아 둔 조회라도 부르지 않고 끝낸다(DN-D034 (4)). */
    @ParameterizedTest
    @CsvSource({"20, false", "10, true"})
    void aLookupWhoseDeadlinePassesWhileSchedulingIsNotMade(int minutesLeft, boolean last, CapturedOutput output) {
        Order order = completedAt(NOW.minus(DAY.multipliedBy(30)).plus(Duration.ofMinutes(minutesLeft)), NOW); // DN-T054
        Instant[] scheduled = {NOW};
        reconcile(50, committing(() -> { }, () -> {
            if (scheduled[0] == NOW && !NOW.equals(time(order, "next_lookup_at"))) {
                scheduled[0] = time(order, "next_lookup_at");
                clock.now = NOW.plus(Duration.ofMinutes(minutesLeft)).plusMillis(1);
            }
        }));
        assertThat(scheduled[0]).as("처음 저장한 일정").isEqualTo(last ? null : NOW.plus(Duration.ofMinutes(15)));
        assertThat(time(order, "next_lookup_at")).as("같은 주기에 끝낸다").isNull();
        assertThat(errors(output, LAST_LOOKUP_FAILED, order)).isEqualTo(1);

        clock.now = NOW.plus(DAY);
        reconcile();

        assertThat(gateway.lookups).isEmpty();
        assertStatus(order, "COMPLETED");
        assertThat(errors(output, LAST_LOOKUP_FAILED, order)).as("다시 남기지 않는다").isEqualTo(1);
    }

    // ---- 장애·느린 응답·점유 ----

    @Test
    void anOutageStopsLookupsButNotTheDatabaseTasks(CapturedOutput output) { // DN-T051
        List<Order> unknowns = Stream.iterate(0, i -> i + 1).limit(5)
                .map(i -> unknownDueAt(NOW.minusSeconds(10 - i))).toList();
        Order completed = completed();
        Order expired = pending(NOW);
        Order stuck = approving(NOW.minus(DAY));
        gateway.behavior = key -> new PaymentLookupResult.Unavailable("status=503");

        reconcile();

        assertThat(gateway.lookups).containsExactly(unknowns.get(0).key(), unknowns.get(1).key(), unknowns.get(2).key());
        assertStatus(expired, "EXPIRED");
        assertStatus(stuck, "UNKNOWN");
        assertStatus(completed, "COMPLETED");

        // 실패한 주문은 뒤로 밀려 다음 주기에는 다른 주문이 먼저다
        gateway.lookups.clear();
        clock.now = NOW.plusSeconds(30);
        reconcile();
        assertThat(gateway.lookups).startsWith(unknowns.get(3).key(), unknowns.get(4).key(), stuck.key());
        assertThat(output).doesNotContain(completed.key()).doesNotContain(stuck.key());
    }

    @Test
    void onlyConsecutiveOutagesStopTheCycle() { // DN-T051
        for (int i = 0; i < 6; i++) {
            unknownDueAt(NOW.minusSeconds(10 - i));
        }
        gateway.behavior = key -> gateway.lookups.size() % 3 == 0 ? new PaymentLookupResult.Uncertain("404")
                : new PaymentLookupResult.Unavailable("timeout");

        reconcile();

        assertThat(gateway.lookups).hasSize(6);
    }

    /** PG가 느려도 응답하면 UNKNOWN이 아무리 많아도 완료 거래를 매 주기 조회한다(④ 조건 4). */
    @Test
    void slowLookupsDoNotStarveCompletedOrders() { // DN-T051
        for (int i = 0; i < 10; i++) {
            unknown();
        }
        List<Order> completed = Stream.generate(this::completed).limit(3).toList();
        gateway.behavior = key -> {
            clock.now = clock.now.plusSeconds(8);
            return new PaymentLookupResult.Uncertain("404");
        };

        reconcile();

        assertThat(gateway.lookups).as("UNKNOWN 20초, 완료 거래 10초 안에 시작한 조회").hasSize(3 + 2);
        assertThat(completed).extracting(Order::key).containsAll(gateway.lookups.subList(3, 5));

        gateway.lookups.clear();
        gateway.behavior = key -> {
            clock.now = clock.now.plusSeconds(40);
            return new PaymentLookupResult.Uncertain("404");
        };
        reconcile();
        assertThat(gateway.lookups).as("아무리 느려도 각각 1건").hasSize(2);
    }

    @Test
    void oneOrderThatCannotBeStoredDoesNotStopTheOthers(CapturedOutput output) { // DN-T051, DN-T015
        Order failing = unknownDueAt(NOW.minusSeconds(1));
        Order other = unknown();
        gateway.behavior = key -> new PaymentLookupResult.Found(done(key.equals(failing.key()) ? failing : other));
        jdbc.execute("CREATE FUNCTION test_reject() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN IF NEW.order_id = "
                + "(SELECT id FROM donation_orders WHERE order_id = '" + failing.id() + "') THEN RAISE EXCEPTION 'no'; "
                + "END IF; RETURN NEW; END $$");
        jdbc.execute("CREATE TRIGGER test_reject BEFORE INSERT ON donations FOR EACH ROW EXECUTE FUNCTION test_reject()");
        try {
            reconcile();
        } finally {
            jdbc.execute("DROP TRIGGER test_reject ON donations");
            jdbc.execute("DROP FUNCTION test_reject()");
        }

        assertStatus(failing, "UNKNOWN");
        assertStatus(other, "COMPLETED");
        assertThat(time(failing, "next_lookup_at")).isEqualTo(NOW.plusSeconds(30));
        assertThat(output).contains(failing.id().toString()).doesNotContain(failing.key());

        clock.now = NOW.plusSeconds(30);
        reconcile();
        assertStatus(failing, "COMPLETED");
        assertThat(count("donations")).isEqualTo(2);
    }
}
