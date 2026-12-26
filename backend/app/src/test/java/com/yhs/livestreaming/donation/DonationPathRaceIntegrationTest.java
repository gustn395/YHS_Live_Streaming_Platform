package com.yhs.livestreaming.donation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static testsupport.TestAuthentications.member;

import com.yhs.livestreaming.donation.app.DonationReconciliationService;
import com.yhs.livestreaming.donation.app.GatewayPayment;
import com.yhs.livestreaming.donation.app.GatewayPaymentStatus;
import com.yhs.livestreaming.donation.app.PaymentApprovalCommand;
import com.yhs.livestreaming.donation.app.PaymentApprovalResult;
import com.yhs.livestreaming.donation.app.PaymentLookupResult;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import testsupport.AppIntegrationTest;
import testsupport.RealCsrf;

/**
 * DN-T033·T048·T011·T012: 한 주문에 승인 요청·대사·Webhook이 겹칠 때의 최종 상태와 후원·Outbox 행 수(DN-D062 (2)). 승인 응답을 기다리는 사이 고착
 * 시간이 지나 대사가 같은 결제를 조회하는 상황이다. 고착 시간 2분은 선점 시각을 옮겨 대신한다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@AppIntegrationTest
@Import(DonationConfirmIntegrationTest.StubGatewayConfiguration.class)
class DonationPathRaceIntegrationTest {

    private static final Duration WAIT = Duration.ofSeconds(10);
    private static final int ROUNDS = 10;

    enum Lookup {
        DONE(GatewayPaymentStatus.DONE, 5_000),
        CANCELED(GatewayPaymentStatus.CANCELED, 0),
        CANCELED_IN_PARTS(GatewayPaymentStatus.PARTIAL_CANCELED, 0),
        PARTIAL(GatewayPaymentStatus.PARTIAL_CANCELED, 3_000),
        ABORTED(GatewayPaymentStatus.ABORTED, 5_000);

        private final GatewayPaymentStatus status;
        private final long balance;

        Lookup(GatewayPaymentStatus status, long balance) {
            this.status = status;
            this.balance = balance;
        }
    }

    enum Approval {
        APPROVED, REJECTED, UNCERTAIN;

        private PaymentApprovalResult resultOf(PaymentApprovalCommand command) {
            return switch (this) {
                case APPROVED -> StubPaymentGateway.approved(command);
                case REJECTED -> new PaymentApprovalResult.Rejected("REJECT_CARD_COMPANY");
                case UNCERTAIN -> new PaymentApprovalResult.Uncertain("timeout");
            };
        }
    }

    enum First { LOOKUP, APPROVAL }

    /** @param canceled 후원 행에 취소 시각이 있는지 */
    private record Outcome(String status, int donations, int outbox, boolean partial, boolean canceled) {
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private StubPaymentGateway gateway;

    @Autowired
    private DonationReconciliationService reconciliation;

    @Autowired
    private JdbcTemplate jdbc;

    private final ExecutorService pool = Executors.newFixedThreadPool(4);
    private DonationFixtures fixtures;
    private String csrf;
    private long donor;
    private long owner;
    private long broadcast;
    private UUID orderId;
    private String key;

    @BeforeEach
    void setUp() throws Exception {
        gateway.reset();
        fixtures = new DonationFixtures(jdbc);
        csrf = RealCsrf.issue(mockMvc);
        donor = fixtures.member("ACTIVE");
        owner = fixtures.member("ACTIVE");
        broadcast = fixtures.broadcast(owner, "LIVE");
        newOrder();
    }

    @AfterEach
    void cleanUp() throws Exception {
        pool.shutdownNow();
        assertThat(pool.awaitTermination(WAIT.toSeconds(), TimeUnit.SECONDS)).isTrue();
        fixtures.cleanUp();
    }

    private void newOrder() {
        orderId = fixtures.order(donor, owner, broadcast, UUID.randomUUID(), "PENDING");
        key = "tgen_" + UUID.randomUUID();
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(WAIT.toSeconds(), TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException ex) {
            throw new AssertionError(ex);
        }
    }

    private static <T> T resultOf(Future<T> future) throws Exception {
        return future.get(WAIT.toSeconds(), TimeUnit.SECONDS);
    }

    /** @return HTTP 상태 */
    private int confirm() throws Exception {
        return mockMvc.perform(post("/api/v1/donations/orders/" + orderId + "/confirm")
                .contentType(MediaType.APPLICATION_JSON).content("{\"paymentKey\":\"" + key + "\",\"amount\":5000}")
                .with(member(donor)).with(RealCsrf.token(csrf))).andReturn().getResponse().getStatus();
    }

    /** 본문의 상태는 믿지 않는 값이다. 확정된 주문도 예약되도록 취소 알림을 보낸다. @return HTTP 상태 */
    private int notifyByWebhook() throws Exception {
        return mockMvc.perform(post("/api/v1/donations/webhooks/toss").contentType(MediaType.APPLICATION_JSON)
                .content("{\"eventType\":\"PAYMENT_STATUS_CHANGED\",\"data\":{\"orderId\":\"" + orderId
                        + "\",\"paymentKey\":\"" + key + "\",\"status\":\"CANCELED\"}}")).andReturn().getResponse().getStatus();
    }

    private void makeStuck() {
        assertThat(jdbc.update("UPDATE donation_orders SET updated_at = updated_at - interval '3 minutes' "
                + "WHERE order_id = ? AND status = 'APPROVING'", orderId)).isEqualTo(1);
    }

    private PaymentLookupResult found(Lookup lookup) {
        return new PaymentLookupResult.Found(new GatewayPayment(key, orderId.toString(), lookup.status, 5_000, "KRW",
                lookup.balance, Instant.now(), true));
    }

    private Outcome outcome() {
        Map<String, Object> row = jdbc.queryForMap("""
                SELECT o.status, count(d.id) AS donations, count(x.id) AS outbox,
                       o.partial_canceled_at IS NOT NULL AS partial, count(d.canceled_at) > 0 AS canceled
                FROM donation_orders o LEFT JOIN donations d ON d.order_id = o.id
                    LEFT JOIN donation_outbox x ON x.donation_id = d.id
                WHERE o.order_id = ? GROUP BY o.id
                """, orderId);
        return new Outcome((String) row.get("status"), ((Number) row.get("donations")).intValue(),
                ((Number) row.get("outbox")).intValue(), (Boolean) row.get("partial"), (Boolean) row.get("canceled"));
    }

    /** {@code rows}는 후원과 Outbox 각각의 행 수, {@code http}는 승인 요청이 받은 상태 코드다. */
    @ParameterizedTest
    @CsvSource({
            "LOOKUP, DONE, APPROVED, 200, COMPLETED, 1, false, false",
            "LOOKUP, DONE, REJECTED, 200, COMPLETED, 1, false, false",
            "LOOKUP, DONE, UNCERTAIN, 200, COMPLETED, 1, false, false",
            "LOOKUP, CANCELED, APPROVED, 409, REFUNDED, 0, false, false",
            "LOOKUP, CANCELED, REJECTED, 409, REFUNDED, 0, false, false",
            "LOOKUP, CANCELED, UNCERTAIN, 409, REFUNDED, 0, false, false",
            "LOOKUP, CANCELED_IN_PARTS, APPROVED, 409, REFUNDED, 0, false, false",
            "LOOKUP, PARTIAL, APPROVED, 202, UNKNOWN, 0, true, false",
            "LOOKUP, PARTIAL, REJECTED, 202, UNKNOWN, 0, true, false",
            "LOOKUP, PARTIAL, UNCERTAIN, 202, UNKNOWN, 0, true, false",
            "LOOKUP, ABORTED, REJECTED, 409, FAILED, 0, false, false",
            "LOOKUP, ABORTED, UNCERTAIN, 409, FAILED, 0, false, false",
            "APPROVAL, DONE, APPROVED, 200, COMPLETED, 1, false, false",
            "APPROVAL, DONE, UNCERTAIN, 202, COMPLETED, 1, false, false",
            "APPROVAL, CANCELED, APPROVED, 200, REFUNDED, 1, false, true",
            "APPROVAL, CANCELED_IN_PARTS, APPROVED, 200, REFUNDED, 1, false, true",
            "APPROVAL, PARTIAL, APPROVED, 200, COMPLETED, 1, true, false",
            "APPROVAL, ABORTED, REJECTED, 202, FAILED, 0, false, false"})
    void theOrderOfResultsDecidesTheOutcome(First first, Lookup lookup, Approval approval, int http, String status, int rows,
                                            boolean partial, boolean canceled) throws Exception {
        CountDownLatch approving = new CountDownLatch(1);
        CountDownLatch lookingUp = new CountDownLatch(1);
        CountDownLatch answerApproval = new CountDownLatch(1);
        CountDownLatch answerLookup = new CountDownLatch(1);
        gateway.behavior = command -> {
            approving.countDown();
            await(answerApproval);
            return approval.resultOf(command);
        };
        gateway.lookup = paymentKey -> {
            lookingUp.countDown();
            await(answerLookup);
            return found(lookup);
        };
        Future<Integer> confirmation = pool.submit(this::confirm);
        await(approving);
        makeStuck();
        Future<?> cycle = pool.submit(reconciliation::reconcile);
        await(lookingUp);
        assertThat(notifyByWebhook()).isEqualTo(200);
        assertThat(fixtures.row(orderId)).as("승인·조회가 모두 끝나지 않은 사이 예약됐다").containsEntry("status", "UNKNOWN")
                .containsEntry("webhook_receipt_no", 1L);

        int answered;
        if (first == First.LOOKUP) {
            answerLookup.countDown();
            resultOf(cycle);
            answerApproval.countDown();
            answered = resultOf(confirmation);
        } else {
            answerApproval.countDown();
            answered = resultOf(confirmation);
            answerLookup.countDown();
            resultOf(cycle);
        }

        Outcome expected = new Outcome(status, rows, rows, partial, canceled);
        assertThat(answered).isEqualTo(http);
        assertThat(outcome()).isEqualTo(expected);
        reconciliation.reconcile(); // 남은 Webhook 예약까지 처리한다
        assertThat(outcome()).as("예약 조회 뒤").isEqualTo(expected);
        boolean reservationKept = status.equals("COMPLETED") || status.equals("UNKNOWN"); // 끝난 주문의 예약은 함께 끝난다
        assertThat(gateway.lookups).as("대사 조회와, 그사이 예약된 조회").hasSize(reservationKept ? 2 : 1);
        assertThat(fixtures.row(orderId)).as("처리하지 않은 예약이 없다").containsEntry("webhook_first_received_at", null);
        assertThat(gateway.calls).hasSize(1);
    }

    /** 결제의 실제 결과와 승인 요청이 받은 응답. 순서에 따라 갈릴 수 있는 결과만 여러 개 적는다. */
    enum Truth {
        PAID(Approval.APPROVED, Lookup.DONE, new Outcome("COMPLETED", 1, 1, false, false)),
        PAID_BUT_ANSWER_LOST(Approval.UNCERTAIN, Lookup.DONE, new Outcome("COMPLETED", 1, 1, false, false)),
        NEVER_PAID(Approval.REJECTED, Lookup.ABORTED, new Outcome("FAILED", 0, 0, false, false)),
        CANCELED_AFTER_APPROVAL(Approval.APPROVED, Lookup.CANCELED, new Outcome("REFUNDED", 0, 0, false, false),
                new Outcome("REFUNDED", 1, 1, false, true), new Outcome("COMPLETED", 1, 1, false, false)),
        PARTLY_CANCELED_AFTER_APPROVAL(Approval.APPROVED, Lookup.PARTIAL, new Outcome("UNKNOWN", 0, 0, true, false),
                new Outcome("COMPLETED", 1, 1, true, false), new Outcome("COMPLETED", 1, 1, false, false));

        private final Approval approval;
        private final Lookup lookup;
        private final Set<Outcome> allowed;

        Truth(Approval approval, Lookup lookup, Outcome... allowed) {
            this.approval = approval;
            this.lookup = lookup;
            this.allowed = Set.of(allowed);
        }
    }

    /** 승인 응답·대사·Webhook 2건을 한꺼번에 풀어 순서를 정하지 않는다. */
    @ParameterizedTest
    @EnumSource
    void anyInterleavingEndsInAnAllowedOutcome(Truth truth) throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            newOrder();
            CountDownLatch approving = new CountDownLatch(1);
            CountDownLatch start = new CountDownLatch(1);
            gateway.behavior = command -> {
                approving.countDown();
                await(start);
                return truth.approval.resultOf(command);
            };
            gateway.lookup = paymentKey -> {
                assertThat(paymentKey).isEqualTo(key);
                return found(truth.lookup);
            };
            Future<Integer> confirmation = pool.submit(this::confirm);
            await(approving);
            makeStuck();
            List<Future<Integer>> others = new ArrayList<>();
            others.add(pool.submit(() -> {
                await(start);
                reconciliation.reconcile();
                return 200;
            }));
            for (int i = 0; i < 2; i++) {
                others.add(pool.submit(() -> {
                    await(start);
                    return notifyByWebhook();
                }));
            }
            start.countDown();
            resultOf(confirmation);
            for (Future<Integer> other : others) {
                assertThat(resultOf(other)).isEqualTo(200);
            }
            reconciliation.reconcile(); // 겹쳐서 건너뛴 주문과 남은 예약을 처리한다

            Outcome outcome = outcome();
            assertThat(truth.allowed).as("%s, %d번째", truth, round + 1).contains(outcome);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM donation_orders o JOIN donations d ON d.order_id = o.id "
                    + "WHERE o.order_id = ? AND o.partial_canceled_at < d.completed_at", Integer.class, orderId))
                    .as("부분 취소를 감지한 뒤에는 확정하지 않는다").isZero();
            boolean cancellationMissed = truth.lookup != Lookup.DONE && outcome.equals(new Outcome("COMPLETED", 1, 1, false, false));
            if (cancellationMissed) {
                assertThat(fixtures.row(orderId)).as("예약된 알림이 있었다면 취소를 놓칠 수 없다").containsEntry("webhook_receipt_no", 0L);
            }
        }
    }
}
