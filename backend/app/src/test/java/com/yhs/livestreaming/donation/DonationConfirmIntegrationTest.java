package com.yhs.livestreaming.donation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static testsupport.TestAuthentications.member;

import com.jayway.jsonpath.JsonPath;
import com.yhs.livestreaming.donation.app.DonationConfirmCommand;
import com.yhs.livestreaming.donation.app.DonationConfirmService;
import com.yhs.livestreaming.donation.app.DonationErrorCode;
import com.yhs.livestreaming.donation.app.DonationLookupRequestService;
import com.yhs.livestreaming.donation.app.DonationOrderRepository;
import com.yhs.livestreaming.donation.app.DonationOrderService;
import com.yhs.livestreaming.donation.app.DonationOrderView;
import com.yhs.livestreaming.donation.app.DonationReconciliationProperties;
import com.yhs.livestreaming.donation.app.DonationReconciliationService;
import com.yhs.livestreaming.donation.app.DonationSettlementService;
import com.yhs.livestreaming.donation.app.GatewayPayment;
import com.yhs.livestreaming.donation.app.GatewayPaymentStatus;
import com.yhs.livestreaming.donation.app.PaymentApprovalResult;
import com.yhs.livestreaming.donation.app.PaymentLookupResult;
import com.yhs.livestreaming.donation.domain.DonationOrder;
import com.yhs.livestreaming.donation.domain.DonationOrderStatus;
import com.yhs.livestreaming.global.error.BusinessException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import testsupport.AppIntegrationTest;
import testsupport.RealCsrf;

/**
 * DN-T005·T007~T014·T034·T042~T044: 결제 승인 REST와 경합(DN-D026~DN-D029), 대사로 복구(DN-T014~T016·T046·T048). 실제 보안 체인·PostgreSQL을 쓰고 결제만 대역이다. 겹치는 순서는 DB
 * 잠금이나 대역 안에서 멈춰 정한다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@AppIntegrationTest
@Import(DonationConfirmIntegrationTest.StubGatewayConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class DonationConfirmIntegrationTest {

    private static final Duration WAIT = Duration.ofSeconds(10);

    @TestConfiguration
    static class StubGatewayConfiguration {
        @Bean
        @Primary
        StubPaymentGateway stubPaymentGateway() {
            return new StubPaymentGateway();
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private StubPaymentGateway gateway;

    @Autowired
    private DonationConfirmService confirmation;

    @Autowired
    private DonationSettlementService settlement;

    @Autowired
    private DonationLookupRequestService requests;

    @Autowired
    private DonationReconciliationService reconciliation;

    @Autowired
    private DonationOrderService orders;

    @Autowired
    private DonationOrderRepository orderRepository;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private final ExecutorService pool = Executors.newFixedThreadPool(8);
    private final String key = "tgen_" + UUID.randomUUID();
    private DonationFixtures fixtures;
    private String csrf;
    private long donor;
    private long owner;
    private long broadcast;
    private UUID orderId;

    @BeforeEach
    void setUp() throws Exception {
        gateway.reset();
        fixtures = new DonationFixtures(jdbc);
        csrf = RealCsrf.issue(mockMvc);
        donor = fixtures.member("ACTIVE");
        owner = fixtures.member("ACTIVE");
        broadcast = fixtures.broadcast(owner, "LIVE");
        orderId = order("PENDING");
    }

    @AfterEach
    void cleanUp() throws Exception {
        pool.shutdownNow();
        assertThat(pool.awaitTermination(WAIT.toSeconds(), TimeUnit.SECONDS)).isTrue();
        fixtures.cleanUp();
    }

    private UUID order(String status) {
        return fixtures.order(donor, owner, broadcast, UUID.randomUUID(), status);
    }

    private static String json(String paymentKey, Object amount) {
        return "{\"paymentKey\":\"" + paymentKey + "\",\"amount\":" + amount + "}";
    }

    private ResultActions post(Object order, long memberId, String body) throws Exception {
        return mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .post("/api/v1/donations/orders/" + order + "/confirm").contentType(MediaType.APPLICATION_JSON)
                .content(body).with(member(memberId)).with(RealCsrf.token(csrf)));
    }

    private ResultActions confirm() throws Exception {
        return post(orderId, donor, json(key, 5_000));
    }

    private static String bodyOf(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private static void assertProblem(ResultActions result, int status, String code) throws Exception {
        result.andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value(code));
    }

    private void assertStatus(String status) {
        assertThat(fixtures.row(orderId)).containsEntry("status", status);
    }

    private void assertConfirmed(int count) {
        assertThat(fixtures.count("donations")).isEqualTo(count);
        assertThat(fixtures.count("donation_outbox")).isEqualTo(count);
    }

    // ---- 응답 ----

    @Test
    void approvalConfirmsTheDonation() throws Exception { // DN-T005, DN-T008
        ResultActions result = post(orderId, donor, "{\"paymentKey\":\"" + key + "\",\"amount\":5000,\"recipientId\":"
                + donor + "}").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("COMPLETED"));

        assertThat(JsonPath.<Map<String, Object>>read(bodyOf(result), "$")).containsOnlyKeys("orderId", "broadcastId",
                "amount", "message", "status", "expiresAt", "createdAt");
        assertThat(bodyOf(result)).doesNotContain(key);
        assertStatus("COMPLETED");
        assertConfirmed(1);
        assertThat(jdbc.queryForMap("SELECT donor_id, recipient_id, amount FROM donations"))
                .containsEntry("donor_id", donor).containsEntry("recipient_id", owner).containsEntry("amount", 5_000L);
    }

    @Test
    void anEndedBroadcastDoesNotBlockAnExistingOrder() throws Exception { // DN-D007 (1)
        jdbc.update("UPDATE broadcasts SET status = 'ENDED', ended_at = now() WHERE id = ?", broadcast);
        confirm().andExpect(status().isOk());
    }

    @Test
    void repeatedApprovalReturnsTheSameOrderWithoutPayingAgain() throws Exception { // DN-T011
        String first = bodyOf(confirm().andExpect(status().isOk()));
        String second = bodyOf(confirm().andExpect(status().isOk()));

        assertThat(second).isEqualTo(first);
        assertThat(gateway.calls).hasSize(1);
        assertConfirmed(1);
    }

    @Test
    void clearRejectionIsTheSameConflictEveryTimeAndHidesTheCode() throws Exception { // DN-T013
        gateway.behavior = command -> new PaymentApprovalResult.Rejected("REJECT_CARD_COMPANY");
        for (int i = 0; i < 2; i++) {
            ResultActions result = confirm();
            assertProblem(result, 409, "DONATION_PAYMENT_REJECTED");
            assertThat(bodyOf(result)).doesNotContain("REJECT_CARD_COMPANY").doesNotContain(key);
        }
        assertThat(gateway.calls).hasSize(1);
        assertThat(fixtures.row(orderId)).containsEntry("status", "FAILED")
                .containsEntry("failure_code", "REJECT_CARD_COMPANY");
        assertConfirmed(0);
    }

    @Test
    void uncertainResultIsAcceptedAsUnknown() throws Exception { // DN-T014
        gateway.behavior = command -> new PaymentApprovalResult.Uncertain("timeout");
        confirm().andExpect(status().isAccepted()).andExpect(jsonPath("$.status").value("UNKNOWN"));
        confirm().andExpect(status().isAccepted());

        assertThat(gateway.calls).hasSize(1);
        assertStatus("UNKNOWN");
        assertConfirmed(0);
    }

    @Test
    void mismatchedApprovalIsUnknownAndLogsNoPaymentData(CapturedOutput output) throws Exception { // DN-T009, DN-T034
        gateway.behavior = command -> new PaymentApprovalResult.Approved(new GatewayPayment("another-payment",
                command.orderId(), GatewayPaymentStatus.DONE, 4_000, "KRW", null, null, false));
        confirm().andExpect(status().isAccepted()).andExpect(jsonPath("$.status").value("UNKNOWN"));

        assertStatus("UNKNOWN");
        assertConfirmed(0);
        assertThat(output).contains("[paymentKey, amount]").doesNotContain(key).doesNotContain("another-payment");
    }

    // ---- 대사로 복구(DN-W05). 실제 앱의 빈과 시계를 쓴다 ----

    private void lookupReturns(GatewayPaymentStatus status, long balance) {
        gateway.lookup = paymentKey -> new PaymentLookupResult.Found(new GatewayPayment(paymentKey, orderId.toString(),
                status, 5_000, "KRW", balance, Instant.now(), true));
    }

    @Test
    void aTimedOutApprovalIsRecoveredByReconciliation(CapturedOutput output) throws Exception { // DN-T014, DN-T015
        gateway.behavior = command -> new PaymentApprovalResult.Uncertain("timeout");
        confirm().andExpect(status().isAccepted());
        lookupReturns(GatewayPaymentStatus.DONE, 5_000);

        reconciliation.reconcile();
        reconciliation.reconcile();

        confirm().andExpect(status().isOk()).andExpect(jsonPath("$.status").value("COMPLETED"));
        assertThat(gateway.calls).hasSize(1);
        assertThat(gateway.lookups).as("확정 뒤에는 하루 뒤에 조회한다").containsExactly(key);
        assertConfirmed(1);
        assertThat(output).doesNotContain(key);
    }

    /** PG는 승인했지만 서버가 결과를 저장하기 전에 꺼진 경우. 주문은 APPROVING으로 남는다. */
    @Test
    void anApprovalLostByARestartIsRecoveredByReconciliation() { // DN-T015, DN-T016
        jdbc.update("UPDATE donation_orders SET status = 'APPROVING', payment_key = ?, "
                + "updated_at = now() - interval '2 minutes' WHERE order_id = ?", key, orderId);
        lookupReturns(GatewayPaymentStatus.DONE, 5_000);

        reconciliation.reconcile();

        assertStatus("COMPLETED");
        assertThat(gateway.calls).isEmpty();
        assertConfirmed(1);
    }

    @Test
    void theReasonOfAReconciledFailureIsNotExposed() throws Exception { // DN-T046
        gateway.behavior = command -> new PaymentApprovalResult.Uncertain("timeout");
        confirm().andExpect(status().isAccepted());
        lookupReturns(GatewayPaymentStatus.ABORTED, 5_000);

        reconciliation.reconcile();

        ResultActions result = confirm();
        assertProblem(result, 409, "DONATION_PAYMENT_REJECTED");
        assertThat(bodyOf(result)).doesNotContain("ABORTED").doesNotContain(key);
        assertThat(fixtures.row(orderId)).containsEntry("lookup_failure_status", "ABORTED");
        assertConfirmed(0);
    }

    /** 대사가 부분 취소를 먼저 본 뒤 승인 성공이 늦게 도착해도 정상 후원이 되지 않는다. */
    @Test
    void aLateApprovalAfterAPartialCancellationStaysInProgress() throws Exception { // DN-T048
        gateway.behavior = command -> {
            settlement.settleUncertain(orderId);
            settlement.settleLookup(orderId, new GatewayPayment(key, orderId.toString(),
                    GatewayPaymentStatus.PARTIAL_CANCELED, 5_000, "KRW", 3_000L, Instant.now(), true));
            return StubPaymentGateway.approved(command);
        };

        confirm().andExpect(status().isAccepted()).andExpect(jsonPath("$.status").value("UNKNOWN"));

        assertConfirmed(0);
    }

    // ---- 거부 ----

    @Test
    void anonymousAndMissingCsrfAreRejected() throws Exception {
        String url = "/api/v1/donations/orders/" + orderId + "/confirm";
        assertProblem(mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(url)
                .contentType(MediaType.APPLICATION_JSON).content(json(key, 5_000)).with(RealCsrf.token(csrf))), 401,
                "AUTH_UNAUTHENTICATED");
        assertProblem(mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(url)
                .contentType(MediaType.APPLICATION_JSON).content(json(key, 5_000)).with(member(donor))), 403,
                "AUTH_CSRF_INVALID");
        assertThat(gateway.calls).isEmpty();
        assertStatus("PENDING");
    }

    @Test
    void missingAndOtherMembersOrdersLookTheSame() throws Exception { // DN-T010
        assertProblem(post(orderId, owner, json(key, 5_000)), 404, "DONATION_ORDER_NOT_FOUND");
        assertProblem(post(UUID.randomUUID(), donor, json(key, 5_000)), 404, "DONATION_ORDER_NOT_FOUND");
        assertProblem(post("1-1-1-1-1", donor, json(key, 5_000)), 404, "DONATION_ORDER_NOT_FOUND");
        assertThat(gateway.calls).isEmpty();
        assertStatus("PENDING");
    }

    @ParameterizedTest
    @ValueSource(strings = {"4999", "5001", "0", "-5000", "9223372036854775808"})
    void anotherAmountIsAConflict(String amount) throws Exception { // DN-T009
        assertProblem(post(orderId, donor, json(key, amount)), 409, "DONATION_AMOUNT_MISMATCH");
        assertThat(gateway.calls).isEmpty();
        assertStatus("PENDING");
    }

    @Test
    void anotherPaymentKeyForTheSameOrderIsAConflict() throws Exception { // DN-T010
        confirm().andExpect(status().isOk());
        assertProblem(post(orderId, donor, json("another-payment", 5_000)), 409, "DONATION_PAYMENT_KEY_MISMATCH");
        assertThat(gateway.calls).hasSize(1);
    }

    @Test
    void aPaymentKeyUsedByAnotherOrderIsAConflictWithoutLeakingIt(CapturedOutput output) throws Exception { // DN-T044
        confirm().andExpect(status().isOk());
        orderId = order("PENDING");

        ResultActions result = confirm();

        assertProblem(result, 409, "DONATION_PAYMENT_KEY_MISMATCH");
        assertThat(bodyOf(result)).doesNotContain(key);
        assertThat(output).doesNotContain(key);
        assertThat(gateway.calls).hasSize(1);
        assertStatus("PENDING");
    }

    /** 다른 주문이 쓴 키는 선점할 때 드러나므로 주문 상태가 먼저다. */
    @Test
    void theStatusIsCheckedBeforeAPaymentKeyUsedByAnotherOrder() throws Exception { // DN-T010
        confirm().andExpect(status().isOk());
        orderId = order("CANCELED");
        assertProblem(confirm(), 409, "DONATION_ORDER_NOT_CONFIRMABLE");
        assertThat(gateway.calls).hasSize(1);
    }

    @ParameterizedTest
    @CsvSource({"CANCELED,DONATION_ORDER_NOT_CONFIRMABLE", "EXPIRED,DONATION_ORDER_NOT_CONFIRMABLE",
            "REFUNDED,DONATION_ORDER_NOT_CONFIRMABLE", "FAILED,DONATION_PAYMENT_REJECTED"})
    void terminalOrdersAreRejected(String status, String code) throws Exception { // DN-T010
        orderId = order(status);
        assertProblem(confirm(), 409, code);
        assertThat(gateway.calls).isEmpty();
        assertStatus(status);
    }

    @Test
    void expiredPendingOrderIsRejectedWithoutChangingIt() throws Exception { // DN-T042
        fixtures.expire(orderId);
        assertProblem(confirm(), 409, "DONATION_ORDER_NOT_CONFIRMABLE");
        assertThat(gateway.calls).isEmpty();
        assertStatus("PENDING");
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"paymentKey\":\"\",\"amount\":null}", "{\"paymentKey\":null}"})
    void missingFieldsAreReportedTogether(String body) throws Exception { // DN-D026 (7)
        ResultActions result = post(orderId, donor, body);
        assertProblem(result, 400, "COMMON_INVALID_INPUT");
        assertThat(JsonPath.<List<String>>read(bodyOf(result), "$.errors[*].field"))
                .containsExactlyInAnyOrder("paymentKey", "amount");
    }

    @Test
    void malformedPaymentKeyIsAFieldErrorWithoutEchoingIt() throws Exception { // DN-D026 (7)
        for (String malformed : new String[] {"secret key", "secret\\u0000", "secret\\ud800", "secret".repeat(34)}) {
            ResultActions result = post(orderId, donor, json(malformed, 5_000));
            assertProblem(result, 400, "COMMON_INVALID_INPUT");
            result.andExpect(jsonPath("$.errors[0].field").value("paymentKey"));
            assertThat(bodyOf(result)).doesNotContain("secret");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"paymentKey\":123,\"amount\":5000}", "{\"paymentKey\":\"k\",\"amount\":\"5000\"}",
            "{\"paymentKey\":\"k\",\"amount\":5000.0}", "[]", "{", ""})
    void wrongJsonTypesAreABadRequest(String body) throws Exception { // DN-D026 (7)
        assertProblem(post(orderId, donor, body), 400, "COMMON_BAD_REQUEST");
        assertStatus("PENDING");
    }

    // ---- 트랜잭션 경계 ----

    @Test
    void theGatewayIsCalledOutsideATransactionAfterTheClaimIsCommitted() throws Exception { // DN-T008
        List<Object> seen = new ArrayList<>();
        gateway.behavior = command -> {
            seen.add(TransactionSynchronizationManager.isActualTransactionActive());
            try { // 다른 연결에서 보이면 커밋된 값이다
                seen.add(pool.submit(() -> fixtures.row(orderId)).get(WAIT.toSeconds(), TimeUnit.SECONDS).get("status"));
            } catch (Exception failure) {
                throw new AssertionError(failure);
            }
            return StubPaymentGateway.approved(command);
        };

        confirm().andExpect(status().isOk());

        assertThat(seen).containsExactly(false, "APPROVING");
    }

    // ---- 저장 실패 ----

    @ParameterizedTest
    @ValueSource(strings = {"approved", "rejected", "uncertain"})
    void failureToStoreTheResultIsAcceptedAsApproving(String kind, CapturedOutput output) throws Exception { // DN-T043
        gateway.behavior = command -> switch (kind) {
            case "approved" -> StubPaymentGateway.approved(command);
            case "rejected" -> new PaymentApprovalResult.Rejected("REJECT_CARD_COMPANY");
            default -> new PaymentApprovalResult.Uncertain("timeout");
        };
        jdbc.execute("ALTER TABLE donation_orders ADD CONSTRAINT test_reject "
                + "CHECK (status NOT IN ('COMPLETED', 'FAILED', 'UNKNOWN'))");
        try {
            confirm().andExpect(status().isAccepted()).andExpect(jsonPath("$.status").value("APPROVING"));
        } finally {
            jdbc.execute("ALTER TABLE donation_orders DROP CONSTRAINT test_reject");
        }
        assertStatus("APPROVING");
        assertConfirmed(0);
        assertThat(output).contains("결제 승인 결과를 저장하지 못했다").contains(orderId.toString()).doesNotContain(key);
    }

    /** 제약 검사를 커밋 때로 미뤄 커밋 자체가 실패하게 한다. */
    @Test
    void failureToCommitTheResultIsAcceptedAsApproving() throws Exception { // DN-T043
        jdbc.execute("CREATE FUNCTION test_reject() RETURNS trigger LANGUAGE plpgsql AS "
                + "$$ BEGIN RAISE EXCEPTION 'commit rejected'; END $$");
        jdbc.execute("CREATE CONSTRAINT TRIGGER test_reject AFTER INSERT ON donation_outbox "
                + "DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION test_reject()");
        try {
            confirm().andExpect(status().isAccepted()).andExpect(jsonPath("$.status").value("APPROVING"));
        } finally {
            jdbc.execute("DROP TRIGGER test_reject ON donation_outbox");
            jdbc.execute("DROP FUNCTION test_reject()");
        }
        assertStatus("APPROVING");
        assertConfirmed(0);
    }

    /** 커밋은 됐는데 연결이 끊겨 예외만 받은 경우. 이미 확정된 주문을 되돌리면 안 된다. */
    @Test
    void anErrorAfterTheCommitDoesNotUndoTheConfirmation() { // DN-T043, DN-D028 (3)
        DonationSettlementService committedThenFailed = new DonationSettlementService(null, null, null, null) {
            @Override
            public DonationOrder settleApproved(UUID order, GatewayPayment payment) {
                settlement.settleApproved(order, payment);
                throw new DataAccessResourceFailureException("connection lost after commit");
            }
        };
        DonationConfirmService service = new DonationConfirmService(orderRepository, committedThenFailed, gateway,
                transactionManager, Clock.systemUTC());

        assertThat(service.confirm(new DonationConfirmCommand(orderId, donor, key, 5_000L)).status())
                .isEqualTo(DonationOrderStatus.APPROVING);

        assertStatus("COMPLETED");
        assertConfirmed(1);
    }

    @Test
    void failureToClaimIsAServerErrorAndDoesNotPay(CapturedOutput output) throws Exception { // DN-T043, DN-T044
        jdbc.execute("ALTER TABLE donation_orders ADD CONSTRAINT test_reject CHECK (status <> 'APPROVING')");
        try {
            assertProblem(confirm(), 500, "COMMON_INTERNAL_ERROR");
        } finally {
            jdbc.execute("ALTER TABLE donation_orders DROP CONSTRAINT test_reject");
        }
        assertThat(gateway.calls).isEmpty();
        assertStatus("PENDING");
        assertThat(output).doesNotContain(key);
    }

    // ---- 경합 ----

    private DonationOrderView confirmDirectly() {
        return confirmation.confirm(new DonationConfirmCommand(orderId, donor, key, 5_000L));
    }

    private <T> List<T> inParallel(int count, Callable<T> work) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        List<Future<T>> running = IntStream.range(0, count).mapToObj(i -> pool.submit(() -> {
            start.await();
            return work.call();
        })).toList();
        start.countDown();
        List<T> results = new ArrayList<>();
        for (Future<T> result : running) {
            results.add(result.get(WAIT.toSeconds(), TimeUnit.SECONDS));
        }
        return results;
    }

    @Test
    void parallelApprovalsPayAndConfirmOnce() throws Exception { // DN-T012
        List<DonationOrderView> views = inParallel(8, this::confirmDirectly);

        assertThat(views).extracting(DonationOrderView::status)
                .isSubsetOf(DonationOrderStatus.APPROVING, DonationOrderStatus.COMPLETED)
                .contains(DonationOrderStatus.COMPLETED);
        assertThat(gateway.calls).hasSize(1);
        assertStatus("COMPLETED");
        assertConfirmed(1);
    }

    @Test
    void anApprovalInProgressIsAcceptedWithoutPayingAgain() throws Exception { // DN-T012
        CountDownLatch called = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        gateway.behavior = command -> {
            called.countDown();
            await(finish);
            return StubPaymentGateway.approved(command);
        };
        Future<DonationOrderView> first = pool.submit(this::confirmDirectly);
        await(called);

        confirm().andExpect(status().isAccepted()).andExpect(jsonPath("$.status").value("APPROVING"));
        finish.countDown();

        assertThat(first.get(WAIT.toSeconds(), TimeUnit.SECONDS).status()).isEqualTo(DonationOrderStatus.COMPLETED);
        assertThat(gateway.calls).hasSize(1);
        assertConfirmed(1);
    }

    /** 대사가 먼저 확정한 뒤 승인 요청의 결과가 늦게 도착한다. */
    @ParameterizedTest
    @ValueSource(strings = {"approved", "rejected", "uncertain"})
    void aLateResultAnswersWithTheOrderSettledElsewhere(String kind) throws Exception { // DN-T011, ④ 조건 2
        gateway.behavior = command -> {
            PaymentApprovalResult.Approved approved = (PaymentApprovalResult.Approved) StubPaymentGateway.approved(command);
            settlement.settleUncertain(orderId);
            settlement.settleApproved(orderId, approved.payment());
            return switch (kind) {
                case "approved" -> approved;
                case "rejected" -> new PaymentApprovalResult.Rejected("REJECT_CARD_COMPANY");
                default -> new PaymentApprovalResult.Uncertain("timeout");
            };
        };

        confirm().andExpect(status().isOk()).andExpect(jsonPath("$.status").value("COMPLETED"));

        assertThat(fixtures.row(orderId)).containsEntry("status", "COMPLETED").containsEntry("failure_code", null);
        assertConfirmed(1);
    }

    @Test
    void parallelSettlementsOfTheSameResultConfirmOnce() throws Exception { // DN-T011
        jdbc.update("UPDATE donation_orders SET status = 'UNKNOWN', payment_key = ? WHERE order_id = ?", key, orderId);
        GatewayPayment payment = new GatewayPayment(key, orderId.toString(), GatewayPaymentStatus.DONE, 5_000, "KRW",
                null, null, false);

        assertThat(inParallel(8, () -> settlement.settleApproved(orderId, payment).getStatus()))
                .containsOnly(DonationOrderStatus.COMPLETED);

        assertConfirmed(1);
    }

    @Test
    void approvalLosesToACancellationThatCommitsFirst() throws Exception { // DN-T007
        Future<Throwable> approval = new TransactionTemplate(transactionManager).execute(status -> {
            orders.cancel(orderId, donor); // 커밋하지 않은 채 행 잠금을 가진다
            Future<Throwable> running = pool.submit(() -> catchThrowable(this::confirmDirectly));
            awaitLockWait();
            return running;
        });

        assertThat(approval.get(WAIT.toSeconds(), TimeUnit.SECONDS)).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.errorCode()).isEqualTo(DonationErrorCode.ORDER_NOT_CONFIRMABLE));
        assertThat(gateway.calls).isEmpty();
        assertStatus("CANCELED");
        assertThat(fixtures.row(orderId)).containsEntry("payment_key", null);
    }

    /** 행 잠금을 기다리는 사이 만료되고, 잠금을 쥔 쪽이 롤백해 주문이 PENDING 그대로인 경우. */
    @Test
    void anOrderThatExpiresWhileWaitingForTheRowIsNotApproved() throws Exception { // DN-T042, DN-D020 (4)
        Throwable thrown = thrownAfterExpiringBehind(
                () -> jdbc.update("UPDATE donation_orders SET status = 'CANCELED' WHERE order_id = ?", orderId),
                this::confirmDirectly);

        assertNotClaimed(thrown);
    }

    /** 같은 paymentKey를 쓰는 다른 주문의 커밋을 기다리는 사이 만료되고, 그쪽이 롤백한 경우. 행 잠금은 이미 얻은 뒤다. */
    @Test
    void anOrderThatExpiresWhileWaitingForThePaymentKeyIsNotApproved() throws Exception { // DN-T042, DN-D020 (4)
        UUID other = order("PENDING");

        Throwable thrown = thrownAfterExpiringBehind(
                () -> jdbc.update("UPDATE donation_orders SET payment_key = ? WHERE order_id = ?", key, other),
                this::confirmDirectly);

        assertNotClaimed(thrown);
    }

    @Test
    void anOrderThatExpiresWhileWaitingForTheRowIsNotCanceled() throws Exception { // DN-T042, DN-D020 (3)
        Throwable thrown = thrownAfterExpiringBehind(
                () -> jdbc.update("UPDATE donation_orders SET updated_at = now() WHERE order_id = ?", orderId),
                () -> orders.cancel(orderId, donor));

        assertConflict(thrown, DonationErrorCode.ORDER_NOT_CANCELABLE);
        assertStatus("PENDING");
    }

    /** 선점이 잠금에서 고착 기준(2분)보다 오래 기다려도, 그 뒤의 정상 승인을 대사가 고착으로 보지 않는다(DN-D031 (1)·(2)). */
    @ParameterizedTest
    @ValueSource(strings = {"row", "paymentKey"})
    void timeSpentWaitingToClaimIsNotCountedAsStuck(String waitsFor) throws Exception { // DN-T051, DN-T013
        AtomicReference<Duration> waited = new AtomicReference<>(Duration.ZERO);
        InstantSource time = () -> Instant.now().plus(waited.get());
        Clock clock = time.withZone(ZoneOffset.UTC);
        DonationReconciliationService scheduler = new DonationReconciliationService(orderRepository, settlement,
                requests, gateway, new DonationReconciliationProperties(null, null, 50), transactionManager, clock);
        gateway.behavior = command -> {
            scheduler.reconcile(); // 승인 응답을 기다리는 사이 대사가 돈다
            assertStatus("APPROVING");
            return new PaymentApprovalResult.Rejected("REJECT_CARD_COMPANY");
        };
        DonationConfirmService service = new DonationConfirmService(orderRepository, settlement, gateway,
                transactionManager, clock);
        UUID other = order("PENDING");

        Future<Throwable> approval = new TransactionTemplate(transactionManager).execute(status -> {
            if (waitsFor.equals("row")) {
                jdbc.update("UPDATE donation_orders SET status = 'CANCELED' WHERE order_id = ?", orderId);
            } else {
                jdbc.update("UPDATE donation_orders SET payment_key = ? WHERE order_id = ?", key, other);
            }
            Future<Throwable> running = pool.submit(() -> catchThrowable(
                    () -> service.confirm(new DonationConfirmCommand(orderId, donor, key, 5_000L))));
            awaitLockWait();
            waited.set(Duration.ofMinutes(3));
            status.setRollbackOnly();
            return running;
        });

        assertConflict(approval.get(WAIT.toSeconds(), TimeUnit.SECONDS), DonationErrorCode.PAYMENT_REJECTED);
        assertThat(fixtures.row(orderId)).containsEntry("status", "FAILED")
                .containsEntry("failure_code", "REJECT_CARD_COMPANY").containsEntry("unknown_since", null);
        assertConfirmed(0);
    }

    private void assertNotClaimed(Throwable thrown) {
        assertConflict(thrown, DonationErrorCode.ORDER_NOT_CONFIRMABLE);
        assertThat(gateway.calls).isEmpty();
        assertThat(fixtures.row(orderId)).containsEntry("status", "PENDING").containsEntry("payment_key", null);
        assertConfirmed(0);
    }

    private static void assertConflict(Throwable thrown, DonationErrorCode code) {
        assertThat(thrown).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.errorCode()).isEqualTo(code));
        assertThat(code.status().value()).isEqualTo(409);
    }

    /** 요청이 {@code hold}의 잠금을 기다리는 동안 주문이 만료되고 {@code hold}는 롤백한다. 요청이 던진 예외를 돌려준다. */
    private Throwable thrownAfterExpiringBehind(Runnable hold, ThrowingCallable request) throws Exception {
        jdbc.update("UPDATE donation_orders SET expires_at = clock_timestamp() + interval '3 seconds' WHERE order_id = ?",
                orderId);
        Instant expiresAt = jdbc.queryForObject("SELECT expires_at FROM donation_orders WHERE order_id = ?",
                OffsetDateTime.class, orderId).toInstant();
        Future<Throwable> running = new TransactionTemplate(transactionManager).execute(status -> {
            hold.run();
            Future<Throwable> waiting = pool.submit(() -> catchThrowable(request));
            awaitLockWait();
            assertThat(Instant.now()).as("만료 전에 기다리기 시작해야 한다").isBefore(expiresAt);
            while (!Instant.now().isAfter(expiresAt)) {
                Thread.onSpinWait();
            }
            status.setRollbackOnly();
            return waiting;
        });
        return running.get(WAIT.toSeconds(), TimeUnit.SECONDS);
    }

    @Test
    void parallelApprovalAndCancellationMakeOneTransition() throws Exception { // DN-T007
        for (int round = 0; round < 10; round++) {
            gateway.reset();
            orderId = order("PENDING");
            String roundKey = key + round;
            CountDownLatch start = new CountDownLatch(1);
            Future<Throwable> approval = pool.submit(() -> {
                start.await();
                return catchThrowable(() -> confirmation.confirm(
                        new DonationConfirmCommand(orderId, donor, roundKey, 5_000L)));
            });
            Future<Throwable> cancel = pool.submit(() -> {
                start.await();
                return catchThrowable(() -> orders.cancel(orderId, donor));
            });
            start.countDown();
            boolean approved = approval.get(WAIT.toSeconds(), TimeUnit.SECONDS) == null;
            boolean canceled = cancel.get(WAIT.toSeconds(), TimeUnit.SECONDS) == null;

            assertThat(approved).isNotEqualTo(canceled);
            assertThat(gateway.calls).hasSize(approved ? 1 : 0);
            assertStatus(approved ? "COMPLETED" : "CANCELED");
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(WAIT.toSeconds(), TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException interrupted) {
            throw new AssertionError(interrupted);
        }
    }

    /** pg_stat_activity는 트랜잭션 안에서 스냅샷이 고정되므로 다른 연결에서 본다. */
    private void awaitLockWait() {
        try {
            pool.submit(() -> {
                Instant deadline = Instant.now().plus(WAIT);
                while (jdbc.queryForObject("SELECT count(*) FROM pg_stat_activity WHERE datname = current_database() "
                        + "AND wait_event_type = 'Lock' AND query ILIKE '%donation_orders%'", Integer.class) == 0) {
                    assertThat(Instant.now()).as("요청이 잠금에서 기다려야 한다").isBefore(deadline);
                    Thread.onSpinWait();
                }
            }).get(WAIT.toSeconds() + 5, TimeUnit.SECONDS);
        } catch (Exception failure) {
            throw new AssertionError(failure);
        }
    }
}
