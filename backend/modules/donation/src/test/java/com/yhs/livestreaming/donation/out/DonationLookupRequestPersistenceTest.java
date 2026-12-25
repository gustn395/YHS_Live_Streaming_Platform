package com.yhs.livestreaming.donation.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.donation.app.DonationLookupRequestService;
import com.yhs.livestreaming.donation.app.DonationOrderRepository;
import com.yhs.livestreaming.donation.app.DonationReconciliationProperties;
import com.yhs.livestreaming.donation.app.DonationReconciliationService;
import com.yhs.livestreaming.donation.app.DonationSettlementService;
import com.yhs.livestreaming.donation.app.DonationWebhookProperties;
import com.yhs.livestreaming.donation.app.GatewayPayment;
import com.yhs.livestreaming.donation.app.GatewayPaymentStatus;
import com.yhs.livestreaming.donation.app.LookupOutcome;
import com.yhs.livestreaming.donation.app.PaymentApprovalCommand;
import com.yhs.livestreaming.donation.app.PaymentApprovalResult;
import com.yhs.livestreaming.donation.app.PaymentGateway;
import com.yhs.livestreaming.donation.app.PaymentLookupResult;
import com.yhs.livestreaming.donation.app.WebhookNotice;
import com.yhs.livestreaming.global.persistence.GlobalJpaConfig;
import java.lang.reflect.Proxy;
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
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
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
import org.springframework.dao.QueryTimeoutException;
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

/** DN-T054·T061·T063~T066·T070: Webhook 조회 예약의 저장·조회·종료(DN-D054~DN-D057). 실제 PostgreSQL에서 PG 조회만 대역으로 바꿔 대사를 돌린다. */
@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({DonationOrderRepositoryAdapter.class, DonationRepositoryAdapter.class, DonationOutboxRepositoryAdapter.class,
        DonationSettlementService.class, DonationLookupRequestService.class, GlobalJpaConfig.class,
        DonationLookupRequestPersistenceTest.ClockConfig.class})
@Testcontainers
@ExtendWith(OutputCaptureExtension.class)
class DonationLookupRequestPersistenceTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private static final Instant NOW = Instant.parse("2026-12-25T00:00:00.123456Z");
    private static final Duration DAY = Duration.ofDays(1);
    private static final Duration INTERVAL = Duration.ofMinutes(10);
    private static final Duration MICRO = Duration.ofNanos(1_000);
    private static final String GAVE_UP = "예약한 결제 조회";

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

    private static final class ProcessDied extends Error {
    }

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

    /** 부를 때마다 새로 만든다. 재시작처럼 메모리 상태가 이어지지 않는다. */
    private void reconcile() {
        reconcile(transactionManager);
    }

    private void reconcileWith(DonationLookupRequestService requests) {
        new DonationReconciliationService(orders, settlement, requests, gateway,
                new DonationReconciliationProperties(null, null, null), transactionManager, clock).reconcile();
    }

    private void reconcile(PlatformTransactionManager transactions) {
        new DonationReconciliationService(orders, settlement, requests, gateway,
                new DonationReconciliationProperties(null, null, null), transactions, clock).reconcile();
    }

    private void reconcileAt(Instant at) {
        clock.now = at;
        gateway.lookups.clear();
        reconcile();
    }

    /** 커밋 직전과 직후에 끼어든다. 커밋 직전에 프로세스가 끝나면 DB가 트랜잭션을 되돌린다. */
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
                    transactionManager.rollback(status);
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

    private Order insert(String status, Instant unknownSince, Instant nextLookupAt) {
        UUID orderId = UUID.randomUUID();
        String key = status.equals("PENDING") ? null : "tgen_" + UUID.randomUUID();
        jdbc.update("INSERT INTO donation_orders (order_id, client_request_id, broadcast_id, donor_id, recipient_id, "
                + "amount, status, payment_key, expires_at, created_at, updated_at, unknown_since, next_lookup_at) "
                + "VALUES (?, ?, 7, 42, 9, 5000, ?, ?, ?, ?, ?, ?, ?)", orderId, UUID.randomUUID(), status, key,
                at(NOW.plus(DAY.multipliedBy(60))), at(NOW), at(NOW), at(unknownSince), at(nextLookupAt));
        return new Order(orderId, key);
    }

    private Order unknown(Instant next) {
        return insert("UNKNOWN", NOW, next);
    }

    private Order completed(Instant completedAt, Instant next) {
        Order order = insert("COMPLETED", null, next);
        jdbc.update("INSERT INTO donations (order_id, broadcast_id, donor_id, recipient_id, amount, completed_at) "
                + "SELECT id, 7, 42, 9, 5000, ? FROM donation_orders WHERE order_id = ?", at(completedAt), order.id());
        return order;
    }

    /** 정기 조회가 아직 남은 완료 거래. */
    private Order scheduled() {
        return completed(NOW.minus(DAY), NOW.plus(DAY.dividedBy(2)));
    }

    /** 정기 조회가 끝난 완료 거래. */
    private Order unscheduled() {
        return completed(NOW.minus(DAY.multipliedBy(40)), null);
    }

    private void receive(Order order, String status) {
        requests.request(new WebhookNotice(order.id().toString(), order.key(), status));
    }

    private void receive(Order order) {
        receive(order, "CANCELED");
    }

    private void setRequest(Order order, Instant firstReceivedAt, Instant allowedAt) {
        jdbc.update("UPDATE donation_orders SET webhook_first_received_at = ?, webhook_lookup_allowed_at = ?, "
                + "webhook_receipt_no = 1 WHERE order_id = ?", at(firstReceivedAt), at(allowedAt), order.id());
    }

    private Map<String, Object> row(Order order) {
        return jdbc.queryForMap("SELECT * FROM donation_orders WHERE order_id = ?", order.id());
    }

    private Map<String, Object> rowWithoutRequest(Order order) {
        return row(order).entrySet().stream().filter(e -> !e.getKey().startsWith("webhook_") && e.getValue() != null)
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    private Instant time(Order order, String column) {
        OffsetDateTime value = jdbc.queryForObject("SELECT " + column + " FROM donation_orders WHERE order_id = ?",
                OffsetDateTime.class, order.id());
        return value == null ? null : value.toInstant();
    }

    private Instant firstReceivedAt(Order order) {
        return time(order, "webhook_first_received_at");
    }

    private Instant allowedAt(Order order) {
        return time(order, "webhook_lookup_allowed_at");
    }

    private long receiptNo(Order order) {
        return (long) row(order).get("webhook_receipt_no");
    }

    private static GatewayPayment payment(Order order, GatewayPaymentStatus status, Long balance) {
        return new GatewayPayment(order.key(), order.id().toString(), status, 5_000, "KRW", balance, NOW, true);
    }

    private static PaymentLookupResult canceled(Order order) {
        return new PaymentLookupResult.Found(payment(order, GatewayPaymentStatus.CANCELED, 0L));
    }

    private static PaymentLookupResult partiallyCanceled(Order order) {
        return new PaymentLookupResult.Found(payment(order, GatewayPaymentStatus.PARTIAL_CANCELED, 3_000L));
    }

    private static PaymentLookupResult done(Order order) {
        return new PaymentLookupResult.Found(payment(order, GatewayPaymentStatus.DONE, 5_000L));
    }

    private static PaymentLookupResult outage() {
        return new PaymentLookupResult.Unavailable("status=503");
    }

    private static int errors(CapturedOutput output, String message, Order order) {
        return (int) output.getAll().lines().filter(line -> line.contains("ERROR") && line.contains(message)
                && line.contains(order.id().toString())).count();
    }

    // ---- 수신(DN-T061, DN-T063) ----

    @ParameterizedTest
    @CsvSource({"UNKNOWN, DONE", "UNKNOWN, CANCELED", "COMPLETED, CANCELED", "COMPLETED, PARTIAL_CANCELED",
            "COMPLETED, 모르는 상태"})
    void aNoticeOnlyStoresARequest(String orderStatus, String noticeStatus) { // DN-T061, DN-T030
        Order order = orderStatus.equals("UNKNOWN") ? unknown(NOW.plus(DAY)) : scheduled();
        Map<String, Object> before = rowWithoutRequest(order);

        receive(order, noticeStatus);

        assertThat(firstReceivedAt(order)).isEqualTo(NOW);
        assertThat(allowedAt(order)).isEqualTo(NOW);
        assertThat(receiptNo(order)).isOne();
        assertThat(rowWithoutRequest(order)).as("상태·정기 일정·횟수·최초 UNKNOWN 시각은 그대로").isEqualTo(before);
    }

    @Test
    void noticesThatDoNotMatchAnEligibleOrderAreIgnored() { // DN-T061
        Order order = scheduled();
        Order other = scheduled();
        String id = order.id().toString();
        List<Order> ineligible = new ArrayList<>(Stream.of("APPROVING", "FAILED", "CANCELED", "EXPIRED", "REFUNDED")
                .map(status -> insert(status, null, null)).toList());
        ineligible.add(unknown(null)); // 조회를 멈춘 주문(DN-D041)
        Order pending = insert("PENDING", null, null);

        for (WebhookNotice notice : List.of(new WebhookNotice(id, other.key(), "CANCELED"),
                new WebhookNotice(id, order.key().toUpperCase(), "CANCELED"),
                new WebhookNotice(id, order.key() + "\0", "CANCELED"),
                new WebhookNotice(id, "\uD800", "CANCELED"),
                new WebhookNotice(id, "k".repeat(100_000), "CANCELED"),
                new WebhookNotice(UUID.randomUUID().toString(), order.key(), "CANCELED"),
                new WebhookNotice(id.toUpperCase(), order.key(), "CANCELED"),
                new WebhookNotice("not-a-uuid", order.key(), "CANCELED"),
                new WebhookNotice(pending.id().toString(), "tgen_x", "DONE"))) {
            requests.request(notice);
        }
        ineligible.forEach(this::receive);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM donation_orders WHERE webhook_receipt_no <> 0 "
                + "OR webhook_first_received_at IS NOT NULL OR webhook_lookup_allowed_at IS NOT NULL", Integer.class)).isZero();
    }

    @Test
    void aDoneNoticeForACompletedOrderChangesNothing() { // DN-T061
        Order fresh = scheduled();
        Order requested = scheduled();
        receive(requested);
        Map<String, Object> before = row(requested);

        receive(fresh, "DONE");
        receive(requested, "DONE");

        assertThat(receiptNo(fresh)).isZero();
        assertThat(firstReceivedAt(fresh)).isNull();
        assertThat(row(requested)).isEqualTo(before);
    }

    @Test
    void repeatedNoticesNeverMoveTheRequest() { // DN-T063
        Order order = scheduled();
        receive(order);
        for (int i = 1; i <= 5; i++) {
            clock.now = NOW.plus(Duration.ofMinutes(i));
            receive(order);
        }

        assertThat(receiptNo(order)).isEqualTo(6);
        assertThat(firstReceivedAt(order)).isEqualTo(NOW);
        assertThat(allowedAt(order)).isEqualTo(NOW);
    }

    /** 시각을 멈춰 두어 모든 수신이 같은 마이크로초다. */
    @Test
    void simultaneousNoticesAreAllCountedAsOneRequest() throws Exception { // DN-T063
        Order order = scheduled();
        ExecutorService pool = Executors.newFixedThreadPool(8);
        // 모두 저장되는 경합을 보려고 이 테스트만 한도를 올린다. 기본 한도는 DonationLookupRequestServiceTest가 본다
        DonationLookupRequestService unlimited = new DonationLookupRequestService(orders,
                new DonationWebhookProperties(null, 8), transactionManager, clock);
        try {
            List<Callable<Void>> notices = IntStream.range(0, 40).<Callable<Void>>mapToObj(i -> () -> {
                unlimited.request(new WebhookNotice(order.id().toString(), order.key(), "CANCELED"));
                return null;
            }).toList();
            for (Future<Void> result : pool.invokeAll(notices)) {
                result.get();
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(receiptNo(order)).isEqualTo(40);
        assertThat(firstReceivedAt(order)).isEqualTo(NOW);
        gateway.behavior = key -> done(order);
        reconcile();
        reconcileAt(NOW.plus(INTERVAL));
        assertThat(gateway.lookups).as("한 번 조회하면 모두 처리된다").isEmpty();
    }

    // ---- 조회(DN-T063, DN-T065) ----

    @Test
    void aRequestIsLookedUpOnceAndDoesNotTouchTheRegularSchedule() { // DN-T065, DN-T030
        Order order = scheduled();
        Map<String, Object> before = rowWithoutRequest(order);
        receive(order);
        gateway.behavior = key -> done(order);

        reconcile();

        assertThat(gateway.lookups).containsExactly(order.key());
        assertThat(firstReceivedAt(order)).isNull();
        assertThat(rowWithoutRequest(order)).isEqualTo(before);
        reconcileAt(NOW.plus(INTERVAL));
        assertThat(gateway.lookups).isEmpty();
    }

    @Test
    void theGatewayDecidesNotTheNotice() { // DN-T030
        Order canceled = unscheduled();
        Order forged = unknown(NOW.plus(DAY));
        receive(canceled, "PARTIAL_CANCELED");
        receive(forged, "CANCELED");
        gateway.behavior = key -> key.equals(canceled.key()) ? canceled(canceled) : done(forged);

        reconcile();

        assertThat(row(canceled)).containsEntry("status", "REFUNDED");
        assertThat(row(forged)).containsEntry("status", "COMPLETED");
        assertThat(firstReceivedAt(canceled)).isNull();
        assertThat(firstReceivedAt(forged)).isNull();
    }

    @Test
    void aNewNoticeAfterALookupWaitsForTheInterval() { // DN-T063
        Order order = scheduled();
        receive(order);
        gateway.behavior = key -> done(order);
        reconcile();
        clock.now = NOW.plus(Duration.ofMinutes(1));
        receive(order);

        assertThat(firstReceivedAt(order)).isEqualTo(clock.now);
        assertThat(allowedAt(order)).isEqualTo(NOW.plus(INTERVAL));
        reconcileAt(NOW.plus(INTERVAL).minus(MICRO));
        assertThat(gateway.lookups).isEmpty();
        reconcileAt(NOW.plus(INTERVAL));
        assertThat(gateway.lookups).containsExactly(order.key());

        clock.now = NOW.plus(DAY.dividedBy(4)); // 간격이 지난 뒤의 수신은 바로 조회할 수 있다
        receive(order);
        assertThat(allowedAt(order)).isEqualTo(clock.now);
    }

    @Test
    void aNoticeDuringASuccessfulLookupBecomesANewRequest() { // DN-T063
        Order order = unscheduled();
        receive(order);
        gateway.behavior = key -> {
            receive(order); // 같은 마이크로초
            return done(order);
        };

        reconcile();

        assertThat(firstReceivedAt(order)).isEqualTo(NOW);
        assertThat(allowedAt(order)).isEqualTo(NOW.plus(INTERVAL));
        gateway.behavior = key -> canceled(order);
        reconcileAt(NOW.plus(INTERVAL));
        assertThat(gateway.lookups).containsExactly(order.key());
        assertThat(row(order)).containsEntry("status", "REFUNDED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"UNKNOWN", "COMPLETED"})
    void aDueRegularLookupAlsoServesTheRequest(String status) { // DN-T065
        Order order = status.equals("UNKNOWN") ? unknown(NOW) : completed(NOW.minus(DAY), NOW);
        receive(order);
        gateway.behavior = key -> outage();

        reconcile();

        assertThat(gateway.lookups).containsExactly(order.key());
        assertThat(row(order)).containsEntry("lookup_count", 1);
        assertThat(time(order, "next_lookup_at"))
                .isEqualTo(status.equals("UNKNOWN") ? NOW.plusSeconds(30) : NOW.plus(DAY));
        assertThat(firstReceivedAt(order)).as("정기 일정이 남아 있어 맡긴다").isNull();
        assertThat(allowedAt(order)).as("Webhook 조회 시도로 센다").isEqualTo(NOW.plus(INTERVAL));
    }

    /** 최소 간격은 Webhook 때문에 더하는 조회에만 적용한다. */
    @Test
    void theIntervalDoesNotDelayRegularLookups() { // DN-T065
        Order order = unknown(NOW.plusSeconds(30));
        receive(order);
        reconcile();
        clock.now = NOW.plusSeconds(10);
        receive(order);

        reconcileAt(NOW.plusSeconds(30));

        assertThat(gateway.lookups).containsExactly(order.key());
        assertThat(time(order, "next_lookup_at")).isEqualTo(NOW.plusSeconds(60));
    }

    @Test
    void requestsComeAfterRegularLookupsAndGetTheirOwnTime() { // DN-T065
        List<Order> requested = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            Order order = scheduled();
            setRequest(order, NOW.minusSeconds(i), NOW.minusSeconds(i));
            requested.add(order);
        }
        Order completed = completed(NOW.minus(DAY), NOW);
        Order unknown = unknown(NOW);
        gateway.behavior = key -> {
            clock.now = clock.now.plusSeconds(13); // 느린 PG
            return new PaymentLookupResult.Uncertain("404");
        };

        reconcile();

        assertThat(gateway.lookups).as("정기 조회 먼저, 예약은 오래된 것부터 예산 10초까지")
                .containsExactly(unknown.key(), completed.key(), requested.get(2).key());
    }

    @Test
    void quickRequestsShareOneThirdOfTheInterval() { // DN-T065
        for (int i = 0; i < 6; i++) {
            receive(scheduled());
        }
        gateway.behavior = key -> {
            clock.now = clock.now.plusSeconds(4);
            return new PaymentLookupResult.Uncertain("404");
        };

        reconcile();

        assertThat(gateway.lookups).hasSize(3); // 0초, 4초, 8초에 시작하고 12초에는 시작하지 않는다
    }

    @Test
    void anOutageAlsoStopsRequestedLookups() { // DN-T065
        for (int i = 0; i < 2; i++) {
            unknown(NOW);
            receive(scheduled());
        }
        gateway.behavior = key -> outage();

        reconcile();

        assertThat(gateway.lookups).hasSize(3);
    }

    @Test
    void requestsOfOrdersThatAreNoLongerLookedUpNeverReachTheGateway() { // DN-T065
        setRequest(unknown(null), NOW, NOW);
        for (String status : List.of("REFUNDED", "FAILED", "CANCELED", "EXPIRED", "APPROVING")) {
            setRequest(insert(status, null, null), NOW, NOW);
        }

        reconcile();

        assertThat(gateway.lookups).isEmpty();
    }

    private enum End { REFUNDED, FAILED, STOPPED }

    /** 예약이 없던 정기 조회 도중에 온 알림도, 그 조회로 주문이 끝나면 함께 끝난다. */
    @ParameterizedTest
    @EnumSource(End.class)
    void endingAnOrderEndsARequestReceivedMeanwhile(End end) { // DN-T065
        Order order = unknown(NOW);
        gateway.behavior = key -> {
            receive(order);
            assertThat(firstReceivedAt(order)).isNotNull();
            return switch (end) {
                case REFUNDED -> canceled(order);
                case FAILED -> new PaymentLookupResult.Found(payment(order, GatewayPaymentStatus.ABORTED, 5_000L));
                case STOPPED -> new PaymentLookupResult.Found(new GatewayPayment(order.key(),
                        UUID.randomUUID().toString(), GatewayPaymentStatus.DONE, 5_000, "KRW", 5_000L, NOW, true));
            };
        };

        reconcile();

        assertThat(row(order)).containsEntry("status", end == End.STOPPED ? "UNKNOWN" : end.name());
        assertThat(firstReceivedAt(order)).isNull();
        reconcileAt(NOW.plus(DAY));
        assertThat(gateway.lookups).isEmpty();
    }

    // ---- 서버 종료(DN-T064) ----

    private enum Death { BEFORE_THE_CALL, DURING_THE_CALL, BEFORE_STORING, BEFORE_FINISHING }

    static Stream<Arguments> deaths() {
        return Stream.of(Death.values()).flatMap(death -> Stream.of(false, true)
                .map(overdue -> Arguments.of(death, overdue)));
    }

    private void dieAt(Death death, Order order) {
        Runnable none = () -> { };
        gateway.behavior = key -> {
            if (death == Death.DURING_THE_CALL) {
                throw new ProcessDied();
            }
            return partiallyCanceled(order);
        };
        PlatformTransactionManager transactions = switch (death) {
            case BEFORE_THE_CALL -> committing(none, () -> { // 조회를 시작한다고 커밋한 직후
                if (allowedAt(order).isAfter(clock.now)) {
                    throw new ProcessDied();
                }
            });
            case BEFORE_FINISHING -> committing(() -> { // 결과는 저장했고 예약은 아직 끝내지 않았다
                if (time(order, "partial_canceled_at") != null) {
                    throw new ProcessDied();
                }
            }, none);
            default -> transactionManager;
        };
        DonationSettlementService dying = new DonationSettlementService(orders, null, null, clock) {
            @Override
            public LookupOutcome settleLookup(UUID id, GatewayPayment payment) {
                throw new ProcessDied();
            }
        };
        assertThatThrownBy(() -> new DonationReconciliationService(orders,
                death == Death.BEFORE_STORING ? dying : settlement, requests, gateway,
                new DonationReconciliationProperties(null, null, null), transactions, clock).reconcile())
                .isInstanceOf(ProcessDied.class);
    }

    @ParameterizedTest
    @MethodSource("deaths")
    void aRequestSurvivesAShutdownAtAnyPoint(Death death, boolean overdue, CapturedOutput output) { // DN-T064
        Order order = unscheduled();
        Instant first = overdue ? NOW.minus(DAY.multipliedBy(3)) : NOW;
        setRequest(order, first, first);

        dieAt(death, order);

        assertThat(gateway.lookups).hasSize(death == Death.BEFORE_THE_CALL ? 0 : 1);
        assertThat(firstReceivedAt(order)).as("예약이 남는다").isEqualTo(first);

        gateway.behavior = key -> canceled(order);
        for (int restart = 0; restart < 3; restart++) {
            reconcileAt(NOW.plusSeconds(restart));
            assertThat(gateway.lookups).as("재시작을 반복해도 간격 안에는 조회하지 않는다").isEmpty();
        }
        reconcileAt(NOW.plus(INTERVAL));
        assertThat(gateway.lookups).containsExactly(order.key());
        assertThat(row(order)).containsEntry("status", "REFUNDED");
        assertThat(errors(output, GAVE_UP, order)).isZero();
    }

    /** 정상 종료는 조회 중인 스레드를 interrupt하고, 끊긴 조회는 PG 장애처럼 보인다. 결과를 모르므로 예약을 끝내지 않는다. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aLookupCutOffByAGracefulShutdownKeepsTheRequest(boolean expired, CapturedOutput output) { // DN-T064
        Order order = expired ? unscheduled() : scheduled();
        Instant first = expired ? NOW.minus(DAY) : NOW;
        setRequest(order, first, first);
        gateway.behavior = key -> {
            Thread.currentThread().interrupt();
            return outage();
        };
        try {
            reconcile();
        } finally {
            Thread.interrupted(); // 다음 테스트로 넘기지 않는다
        }

        assertThat(gateway.lookups).hasSize(1);
        assertThat(firstReceivedAt(order)).isEqualTo(first);
        assertThat(errors(output, GAVE_UP, order)).isZero();
        gateway.behavior = key -> canceled(order);
        reconcileAt(NOW.plus(INTERVAL));
        assertThat(row(order)).containsEntry("status", "REFUNDED");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aFinishedRequestIsNotLookedUpAfterARestart(boolean failed) { // DN-T064
        Order order = unscheduled();
        setRequest(order, NOW.minus(DAY), NOW.minus(DAY)); // 실패하면 기한이 끝난다
        gateway.behavior = key -> failed ? outage() : done(order);
        reconcile();
        assertThat(gateway.lookups).hasSize(1);

        for (int i = 1; i <= 3; i++) {
            reconcileAt(NOW.plus(INTERVAL.multipliedBy(i)));
            assertThat(gateway.lookups).isEmpty();
        }
    }

    /** 대사가 꺼진 동안 받은 알림은 재시도 기한(24시간)이 지난 뒤에 켜도 조회한다(DN-D057 (5), DN-D061). */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void requestsStoredWhileReconciliationWasOffAreLookedUpOnceItIsBack(boolean failing, CapturedOutput output) { // DN-T070
        Order order = unscheduled();
        receive(order);
        gateway.behavior = key -> failing ? outage() : canceled(order);

        reconcileAt(NOW.plus(DAY.multipliedBy(3)));

        assertThat(gateway.lookups).containsExactly(order.key());
        assertThat(firstReceivedAt(order)).isNull();
        assertThat(row(order)).containsEntry("status", failing ? "COMPLETED" : "REFUNDED");
        assertThat(errors(output, GAVE_UP, order)).as("기한이 지난 실패는 다시 시도하지 않고 알린다").isEqualTo(failing ? 1 : 0);
    }

    // ---- 예약을 확인하는 동안 지난 정기 조회 기한(DN-T054) ----

    private static final String LAST_LOOKUP_FAILED = "마지막 자동 조회";

    /** 정기 조회와 함께 처리할 예약을 확인하는 동안 {@code later}가 된다. {@code failures}번째까지는 저장에 실패한다. */
    private DonationLookupRequestService slowToStart(Instant later, int failures) {
        int[] starts = new int[1];
        return new DonationLookupRequestService(orders, new DonationWebhookProperties(null, null), transactionManager,
                clock) {
            @Override
            public Long start(UUID orderId, boolean regular) {
                Long receiptNo = super.start(orderId, regular);
                clock.now = later;
                if (starts[0]++ < failures) {
                    throw new QueryTimeoutException("예약 저장 실패");
                }
                return receiptNo;
            }
        };
    }

    /** 기한까지 {@code minutesLeft}분 남은, 지금 정기 조회할 완료 거래. */
    private Order nearDeadline(int minutesLeft) {
        return completed(NOW.minus(DAY.multipliedBy(30)).plus(Duration.ofMinutes(minutesLeft)), NOW);
    }

    @ParameterizedTest
    @ValueSource(ints = {10, 20}) // 마지막 조회, 다음 일정이 남은 조회
    void aRegularLookupWhoseDeadlinePassedMeanwhileIsNotMade(int minutesLeft, CapturedOutput output) {
        Order order = nearDeadline(minutesLeft);
        Instant over = NOW.plus(Duration.ofMinutes(minutesLeft)).plusMillis(1);

        reconcileWith(slowToStart(over, 0));

        assertThat(gateway.lookups).isEmpty();
        assertThat(time(order, "next_lookup_at")).isNull();
        assertThat(errors(output, LAST_LOOKUP_FAILED, order)).isOne();
        reconcileAt(over.plus(DAY));
        assertThat(gateway.lookups).isEmpty();
        assertThat(errors(output, LAST_LOOKUP_FAILED, order)).as("다시 남기지 않는다").isOne();
    }

    @Test
    void aRequestIsLookedUpEvenIfTheRegularDeadlinePassedMeanwhile(CapturedOutput output) {
        Order order = nearDeadline(10);
        setRequest(order, NOW, NOW);
        gateway.behavior = key -> canceled(order);

        reconcileWith(slowToStart(NOW.plus(Duration.ofMinutes(10)).plusMillis(1), 0));

        assertThat(gateway.lookups).containsExactly(order.key());
        assertThat(row(order)).containsEntry("status", "REFUNDED");
        assertThat(errors(output, LAST_LOOKUP_FAILED, order)).isZero();
    }

    /** 저장하지 못한 예약은 이 조회의 예외 근거가 되지 못한다. 예약은 남아 뒤의 예약 조회가 한 번만 조회한다. */
    @Test
    void aRequestThatCouldNotBeStartedDoesNotExtendTheRegularDeadline(CapturedOutput output) {
        Order order = nearDeadline(10);
        setRequest(order, NOW, NOW);
        gateway.behavior = key -> canceled(order);

        reconcileWith(slowToStart(NOW.plus(Duration.ofMinutes(10)).plusMillis(1), 1));

        assertThat(errors(output, LAST_LOOKUP_FAILED, order)).isOne();
        assertThat(gateway.lookups).containsExactly(order.key());
        assertThat(row(order)).containsEntry("status", "REFUNDED");
    }

    /** 기한 안의 완료 거래와, 기한이 없는 UNKNOWN은 예약이 없거나 저장하지 못해도 평소처럼 정기 조회한다. */
    @ParameterizedTest
    @CsvSource({"COMPLETED, false, 0", "COMPLETED, true, 0", "COMPLETED, true, 9", "UNKNOWN, false, 0", "UNKNOWN, true, 0",
            "UNKNOWN, true, 9"})
    void aRegularLookupWithinItsPeriodNeverDependsOnTheRequest(String status, boolean requested, int failures,
                                                               CapturedOutput output) {
        // COMPLETED는 확인이 끝난 시각이 기한과 같다(아직 지나지 않았다). UNKNOWN은 30일이 훨씬 지나도 기한이 없다
        Order order = status.equals("UNKNOWN") ? unknown(NOW) : nearDeadline(10);
        Instant later = status.equals("UNKNOWN") ? NOW.plus(DAY.multipliedBy(40)) : NOW.plus(Duration.ofMinutes(10));
        if (requested) {
            setRequest(order, NOW, NOW);
        }
        gateway.behavior = key -> canceled(order);

        reconcileWith(slowToStart(later, failures));

        assertThat(gateway.lookups).containsExactly(order.key());
        assertThat(row(order)).containsEntry("status", "REFUNDED");
        assertThat(errors(output, LAST_LOOKUP_FAILED, order)).isZero();
    }

    // ---- 실패(DN-T066) ----

    private enum Failure { OUTAGE, UNCERTAIN, NO_BALANCE, CONTRADICTION, NOT_STORED }

    private void reconcileFailing(Failure failure, Order order, Runnable meanwhile) {
        gateway.behavior = key -> {
            meanwhile.run();
            return switch (failure) {
                case OUTAGE -> outage();
                case UNCERTAIN -> new PaymentLookupResult.Uncertain("status=404");
                case NO_BALANCE -> new PaymentLookupResult.Found(payment(order, GatewayPaymentStatus.CANCELED, null));
                case CONTRADICTION -> new PaymentLookupResult.Found(payment(order, GatewayPaymentStatus.ABORTED, 5_000L));
                case NOT_STORED -> canceled(order);
            };
        };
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

    @ParameterizedTest
    @EnumSource(Failure.class)
    void withoutARegularLookupAFailureIsRetriedUntilTheDeadline(Failure failure, CapturedOutput output) { // DN-T066
        Order order = unscheduled();
        receive(order);

        reconcileFailing(failure, order, () -> { });

        assertThat(gateway.lookups).hasSize(1);
        assertThat(firstReceivedAt(order)).isEqualTo(NOW);
        assertThat(allowedAt(order)).isEqualTo(NOW.plus(INTERVAL));
        assertThat(time(order, "next_lookup_at")).as("정기 조회를 되살리지 않는다").isNull();
        assertThat(errors(output, GAVE_UP, order)).isZero();

        clock.now = NOW.plus(DAY).minus(INTERVAL); // 다음 가능 시각이 기한과 같다
        reconcileFailing(failure, order, () -> { });
        assertThat(firstReceivedAt(order)).isNull();
        assertThat(errors(output, GAVE_UP, order)).isOne();
        assertThat(output).doesNotContain(order.key());
    }

    @Test
    void theLastRetryIsTheOneWhoseNextTurnReachesTheDeadline(CapturedOutput output) { // DN-T066
        Order order = unscheduled();
        receive(order);
        gateway.behavior = key -> outage();

        reconcileAt(NOW.plus(DAY).minus(INTERVAL).minus(MICRO));
        assertThat(firstReceivedAt(order)).isEqualTo(NOW);
        reconcileAt(NOW.plus(DAY).minus(MICRO));

        assertThat(gateway.lookups).hasSize(1);
        assertThat(firstReceivedAt(order)).isNull();
        assertThat(errors(output, GAVE_UP, order)).isOne();
    }

    @ParameterizedTest
    @EnumSource(Failure.class)
    void withARegularLookupLeftAFailureIsNotRetried(Failure failure, CapturedOutput output) { // DN-T066
        Order order = scheduled();
        receive(order);

        reconcileFailing(failure, order, () -> { });

        assertThat(gateway.lookups).hasSize(1);
        assertThat(firstReceivedAt(order)).isNull();
        assertThat(errors(output, GAVE_UP, order)).isZero();
    }

    /** 30일이 지났는지가 아니라 다음 일정이 있는지로 판단한다. 마지막 정기 조회는 30일이 되기 전에 끝난다(DN-D038). */
    @ParameterizedTest
    @EnumSource(Failure.class)
    void aFailedLastRegularLookupIsRetriedForTheRequest(Failure failure) { // DN-T066
        Order order = completed(NOW.minus(DAY.multipliedBy(30)).plus(Duration.ofMinutes(10)), NOW);
        receive(order);

        reconcileFailing(failure, order, () -> { });

        assertThat(time(order, "next_lookup_at")).isNull();
        assertThat(firstReceivedAt(order)).isEqualTo(NOW);
        gateway.behavior = key -> canceled(order);
        reconcileAt(NOW.plus(INTERVAL));
        assertThat(row(order)).containsEntry("status", "REFUNDED");
    }

    /** 일정이 저장돼 있어도 조회 기간이 끝났으면 정기 조회는 하지 않으므로 남은 일정이 아니다. */
    @Test
    void aScheduleBeyondThePeriodIsNotARemainingLookup() { // DN-T066
        Order order = completed(NOW.minus(DAY.multipliedBy(31)), NOW.plus(DAY));
        receive(order);
        gateway.behavior = key -> outage();

        reconcile();

        assertThat(firstReceivedAt(order)).isEqualTo(NOW);
    }

    static Stream<Function<Order, GatewayPayment>> mismatches() {
        return Stream.of(
                o -> new GatewayPayment("tgen_other", o.id().toString(), GatewayPaymentStatus.CANCELED, 5_000, "KRW", 0L, NOW, true),
                o -> new GatewayPayment(o.key(), UUID.randomUUID().toString(), GatewayPaymentStatus.CANCELED, 5_000, "KRW", 0L, NOW, true),
                o -> new GatewayPayment(o.key(), o.id().toString(), GatewayPaymentStatus.CANCELED, 4_999, "KRW", 0L, NOW, true),
                o -> new GatewayPayment(o.key(), o.id().toString(), GatewayPaymentStatus.CANCELED, 5_000, "USD", 0L, NOW, true));
    }

    @ParameterizedTest
    @MethodSource("mismatches")
    void aPaymentOfAnotherOrderIsReportedButNotRetried(Function<Order, GatewayPayment> payment, CapturedOutput output) {
        Order order = unscheduled(); // DN-T066
        receive(order);
        gateway.behavior = key -> new PaymentLookupResult.Found(payment.apply(order));

        reconcile();

        assertThat(gateway.lookups).hasSize(1);
        assertThat(row(order)).containsEntry("status", "COMPLETED");
        assertThat(firstReceivedAt(order)).isNull();
        assertThat(errors(output, "후원 주문과 다르다", order)).isOne();
        assertThat(errors(output, GAVE_UP, order)).isZero();
    }

    @Test
    void aNoticeDuringAFailedLookupDoesNotExtendTheDeadline() { // DN-T066
        Order order = unscheduled();
        receive(order);
        clock.now = NOW.plus(Duration.ofHours(1));

        reconcileFailing(Failure.OUTAGE, order, () -> receive(order));

        assertThat(receiptNo(order)).isEqualTo(2);
        assertThat(firstReceivedAt(order)).isEqualTo(NOW);
        assertThat(allowedAt(order)).isEqualTo(clock.now.plus(INTERVAL));
    }

    @Test
    void aNoticeDuringTheFinalFailureStartsOverButTheFailureIsReported(CapturedOutput output) { // DN-T066
        Order order = unscheduled();
        receive(order);
        clock.now = NOW.plus(DAY);

        reconcileFailing(Failure.OUTAGE, order, () -> receive(order));

        assertThat(errors(output, GAVE_UP, order)).isOne();
        assertThat(firstReceivedAt(order)).isEqualTo(clock.now);
        assertThat(allowedAt(order)).isEqualTo(clock.now.plus(INTERVAL));

        reconcileFailing(Failure.OUTAGE, order, () -> { });
        assertThat(errors(output, GAVE_UP, order)).as("새 예약의 기한은 새로 센다").isOne();
    }

    @Test
    void aNoticeDuringAFailedLookupSurvivesEvenWithARegularLookupLeft() { // DN-T066
        Order order = scheduled();
        receive(order);

        reconcileFailing(Failure.OUTAGE, order, () -> receive(order));

        assertThat(firstReceivedAt(order)).isEqualTo(NOW);
    }

    /**
     * 결과를 처리하는 트랜잭션은 주문 행을 잠그고 읽는다. 잠그지 않으면 읽은 뒤에 온 알림을 모르고 예약을 끝내, 200을 보낸 알림이 사라진다.
     */
    @Test
    void aNoticeRacingWithTheFinishIsNeverLost() throws Exception { // DN-T066
        Order order = unscheduled();
        receive(order);
        gateway.behavior = key -> done(order);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        List<Future<?>> racing = new ArrayList<>();
        DonationOrderRepository interrupted = (DonationOrderRepository) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[] {DonationOrderRepository.class}, (proxy, method, arguments) -> {
                    Object result = method.invoke(orders, arguments);
                    if (method.getName().equals("findLookupRequestForUpdate")) { // 읽었고 아직 끝내지 않았다
                        racing.add(pool.submit(() -> receive(order)));
                        awaitBlockedOrDone(racing.get(0));
                    }
                    return result;
                });
        try {
            new DonationReconciliationService(orders, settlement,
                    new DonationLookupRequestService(interrupted, new DonationWebhookProperties(null, null),
                            transactionManager, clock), gateway,
                    new DonationReconciliationProperties(null, null, null), transactionManager, clock).reconcile();
            assertThat(racing).hasSize(1);
            racing.get(0).get();
        } finally {
            pool.shutdownNow();
        }

        assertThat(receiptNo(order)).isEqualTo(2);
        assertThat(firstReceivedAt(order)).isEqualTo(NOW);
        assertThat(allowedAt(order)).isEqualTo(NOW.plus(INTERVAL));
    }

    private void awaitBlockedOrDone(Future<?> notice) {
        long deadline = System.nanoTime() + Duration.ofSeconds(4).toNanos();
        while (!notice.isDone()
                && jdbc.queryForObject("SELECT count(*) FROM pg_locks WHERE NOT granted", Integer.class) == 0) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("수신이 끝나지도 기다리지도 않는다");
            }
            Thread.onSpinWait();
        }
    }
}
