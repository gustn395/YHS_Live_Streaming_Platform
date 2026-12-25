package com.yhs.livestreaming.donation.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.yhs.livestreaming.donation.app.InvalidDonationOrderException.Violation;
import com.yhs.livestreaming.donation.domain.DonationAmount;
import com.yhs.livestreaming.donation.domain.DonationMessage;
import com.yhs.livestreaming.donation.domain.DonationOrder;
import com.yhs.livestreaming.donation.domain.DonationOrderStatus;
import com.yhs.livestreaming.global.error.BusinessException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** 승인 유스케이스(DN-D026·DN-D028)의 판정 순서와 응답. 실제 DB·동시 요청은 app {@code DonationConfirmIntegrationTest}가 본다. */
@ExtendWith(OutputCaptureExtension.class)
class DonationConfirmServiceTest {

    private static final long DONOR = 42;
    private static final String KEY = "tgen_payment-key-1";
    private static final Instant NOW = Instant.parse("2026-12-24T08:00:00.123456Z");

    private final DonationOrderRepository orders = mock(DonationOrderRepository.class);
    private final DonationSettlementService settlement = mock(DonationSettlementService.class);
    private final PaymentGateway gateway = mock(PaymentGateway.class);
    private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    private final UUID orderId = UUID.randomUUID();
    private final DonationConfirmService service = new DonationConfirmService(orders, settlement, gateway, transactions,
            Clock.fixed(NOW.plusNanos(789), ZoneOffset.UTC));

    private DonationOrder order(DonationOrderStatus status, String paymentKey, Instant expiresAt) {
        DonationOrder order = DonationOrder.place(orderId, UUID.randomUUID(), 7, DONOR, 9, new DonationAmount(5_000),
                DonationMessage.of(null), expiresAt.minus(Duration.ofMinutes(30)), Duration.ofMinutes(30));
        ReflectionTestUtils.setField(order, "status", status);
        ReflectionTestUtils.setField(order, "paymentKey", paymentKey);
        return order;
    }

    private DonationOrder order(DonationOrderStatus status) {
        return order(status, status == DonationOrderStatus.PENDING ? null : KEY, NOW.plusSeconds(60));
    }

    private void stored(DonationOrder first, DonationOrder... next) {
        given(orders.findByOrderIdAndDonor(orderId, DONOR)).willReturn(Optional.of(first),
                java.util.Arrays.stream(next).map(Optional::of).<Optional<DonationOrder>>toArray(Optional[]::new));
    }

    /** 선점에 성공한 주문. */
    private void claimed() {
        stored(order(DonationOrderStatus.PENDING), order(DonationOrderStatus.APPROVING));
        given(orders.claimApproval(orderId, DONOR, KEY, NOW)).willReturn(true);
    }

    private DonationOrderView confirm() {
        return service.confirm(new DonationConfirmCommand(orderId, DONOR, KEY, 5_000L));
    }

    private static void assertCode(Throwable thrown, DonationErrorCode code) {
        assertThat(thrown).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.errorCode()).isEqualTo(code));
    }

    private void assertRejectedWithoutPayment(DonationConfirmCommand command, DonationErrorCode code) {
        assertCode(catchThrowable(() -> service.confirm(command)), code);
        verifyNoInteractions(gateway, settlement);
    }

    private GatewayPayment payment() {
        return new GatewayPayment(KEY, orderId.toString(), GatewayPaymentStatus.DONE, 5_000, "KRW", null, null, false);
    }

    // ---- 트랜잭션 경계 ----

    @Test
    void refusesAnOuterTransactionBeforeStartingItsOwn() { // DN-T008, ④ 조건 1
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThatThrownBy(this::confirm).isInstanceOf(IllegalTransactionStateException.class);
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
        verifyNoInteractions(transactions, orders, gateway, settlement);
    }

    @Test
    void callsTheGatewayAfterTheClaimIsCommittedWithTheStoredAmount() { // DN-T008
        claimed();
        given(gateway.approve(any())).willReturn(new PaymentApprovalResult.Approved(payment()));
        given(settlement.settleApproved(orderId, payment())).willReturn(order(DonationOrderStatus.COMPLETED));

        assertThat(confirm().status()).isEqualTo(DonationOrderStatus.COMPLETED);

        InOrder sequence = inOrder(orders, transactions, gateway, settlement);
        sequence.verify(orders).claimApproval(orderId, DONOR, KEY, NOW);
        sequence.verify(transactions).commit(any());
        sequence.verify(gateway).approve(new PaymentApprovalCommand(KEY, orderId.toString(), 5_000));
        sequence.verify(settlement).settleApproved(orderId, payment());
    }

    // ---- 요청 값과 주문 상태 ----

    @ParameterizedTest
    @ValueSource(strings = {"has space", "tab\t", "\u0000", "\u00a0", "\ud800"})
    void malformedPaymentKeyIsAnInputError(String key) { // DN-D026 (7)
        assertThatThrownBy(() -> service.confirm(new DonationConfirmCommand(orderId, DONOR, key, 5_000L)))
                .isInstanceOfSatisfying(InvalidDonationOrderException.class,
                        e -> assertThat(e.violations()).containsExactly(Violation.PAYMENT_KEY_MALFORMED));
        verifyNoInteractions(orders, gateway);
    }

    @Test
    void paymentKeyLengthLimitAndMissingValuesAreInputErrors() { // DN-D026 (7)
        assertThatThrownBy(() -> service.confirm(new DonationConfirmCommand(orderId, DONOR, "k".repeat(201), 5_000L)))
                .isInstanceOfSatisfying(InvalidDonationOrderException.class,
                        e -> assertThat(e.violations()).containsExactly(Violation.PAYMENT_KEY_MALFORMED));
        for (String missing : new String[] {null, ""}) {
            assertThatThrownBy(() -> service.confirm(new DonationConfirmCommand(orderId, DONOR, missing, null)))
                    .isInstanceOfSatisfying(InvalidDonationOrderException.class, e -> assertThat(e.violations())
                            .containsExactly(Violation.PAYMENT_KEY_MISSING, Violation.AMOUNT_MISSING));
        }
        stored(order(DonationOrderStatus.COMPLETED, "k".repeat(200), NOW.plusSeconds(60)));
        assertThat(service.confirm(new DonationConfirmCommand(orderId, DONOR, "k".repeat(200), 5_000L)).status())
                .isEqualTo(DonationOrderStatus.COMPLETED);
    }

    @Test
    void missingAndOtherMembersOrdersAreNotFound() { // DN-T010
        stored(order(DonationOrderStatus.PENDING));
        assertRejectedWithoutPayment(new DonationConfirmCommand(orderId, DONOR + 1, KEY, 1L),
                DonationErrorCode.ORDER_NOT_FOUND);
    }

    @ParameterizedTest
    @EnumSource(DonationOrderStatus.class)
    void amountIsCheckedBeforeThePaymentKeyAndTheStatus(DonationOrderStatus status) { // DN-T009, DN-T010
        stored(order(status));
        assertRejectedWithoutPayment(new DonationConfirmCommand(orderId, DONOR, "other-key", 5_001L),
                DonationErrorCode.AMOUNT_MISMATCH);
    }

    @ParameterizedTest
    @EnumSource(value = DonationOrderStatus.class, mode = EnumSource.Mode.EXCLUDE, names = "PENDING")
    void anotherPaymentKeyIsRejectedInEveryStatus(DonationOrderStatus status) { // DN-T010
        stored(order(status));
        assertRejectedWithoutPayment(new DonationConfirmCommand(orderId, DONOR, "other-key", 5_000L),
                DonationErrorCode.PAYMENT_KEY_MISMATCH);
    }

    @ParameterizedTest
    @EnumSource(value = DonationOrderStatus.class, names = {"COMPLETED", "APPROVING", "UNKNOWN"})
    void repeatedRequestsGetTheCurrentOrder(DonationOrderStatus status) { // DN-T011, DN-T012
        stored(order(status));

        assertThat(confirm().status()).isEqualTo(status);

        verify(orders, never()).claimApproval(any(), anyLong(), anyString(), any());
        verifyNoInteractions(gateway, settlement);
    }

    @Test
    void terminalOrdersAreRejected() { // DN-T010, DN-D026 (5)
        DonationConfirmCommand command = new DonationConfirmCommand(orderId, DONOR, KEY, 5_000L);
        stored(order(DonationOrderStatus.FAILED));
        assertRejectedWithoutPayment(command, DonationErrorCode.PAYMENT_REJECTED);
        for (DonationOrderStatus status : new DonationOrderStatus[] {DonationOrderStatus.REFUNDED,
                DonationOrderStatus.CANCELED, DonationOrderStatus.EXPIRED}) {
            stored(order(status, status == DonationOrderStatus.REFUNDED ? KEY : null, NOW.plusSeconds(60)));
            assertRejectedWithoutPayment(command, DonationErrorCode.ORDER_NOT_CONFIRMABLE);
        }
        stored(order(DonationOrderStatus.PENDING, null, NOW)); // 만료 시각과 같으면 만료다(DN-T042)
        assertRejectedWithoutPayment(command, DonationErrorCode.ORDER_NOT_CONFIRMABLE);
        verify(orders, never()).claimApproval(any(), anyLong(), anyString(), any());
    }

    // ---- 선점 경합 ----

    @Test
    void losingTheClaimAnswersFromTheLatestOrder() { // DN-T012, DN-D026 (4)
        stored(order(DonationOrderStatus.PENDING), order(DonationOrderStatus.APPROVING));

        assertThat(confirm().status()).isEqualTo(DonationOrderStatus.APPROVING);

        verifyNoInteractions(gateway, settlement);
    }

    @Test
    void losingTheClaimChecksTheRequestValuesAgain() { // DN-D026 (4)
        stored(order(DonationOrderStatus.PENDING),
                order(DonationOrderStatus.COMPLETED, "winner-key", NOW.plusSeconds(60)));
        assertRejectedWithoutPayment(new DonationConfirmCommand(orderId, DONOR, KEY, 5_000L),
                DonationErrorCode.PAYMENT_KEY_MISMATCH);
    }

    @Test
    void losingTheClaimToACancellationIsNotConfirmable() { // DN-T007
        stored(order(DonationOrderStatus.PENDING), order(DonationOrderStatus.CANCELED, null, NOW.plusSeconds(60)));
        assertRejectedWithoutPayment(new DonationConfirmCommand(orderId, DONOR, KEY, 5_000L),
                DonationErrorCode.ORDER_NOT_CONFIRMABLE);
    }

    @Test
    void onlyTheDuplicatePaymentKeyBecomesAMismatch() { // DN-T044
        stored(order(DonationOrderStatus.PENDING));
        given(orders.claimApproval(orderId, DONOR, KEY, NOW)).willThrow(new DuplicatePaymentKeyException());
        assertRejectedWithoutPayment(new DonationConfirmCommand(orderId, DONOR, KEY, 5_000L),
                DonationErrorCode.PAYMENT_KEY_MISMATCH);
    }

    // ---- 결과 ----

    @Test
    void clearRejectionStoresTheCodeAndIsAConflict() { // DN-T013
        claimed();
        given(gateway.approve(any())).willReturn(new PaymentApprovalResult.Rejected("REJECT_CARD_COMPANY"));
        given(settlement.settleRejected(orderId, "REJECT_CARD_COMPANY")).willReturn(order(DonationOrderStatus.FAILED));

        assertCode(catchThrowable(this::confirm), DonationErrorCode.PAYMENT_REJECTED);
    }

    @Test
    void uncertainResultIsReturnedAsUnknown() { // DN-T014
        claimed();
        given(gateway.approve(any())).willReturn(new PaymentApprovalResult.Uncertain("timeout"));
        given(settlement.settleUncertain(orderId)).willReturn(order(DonationOrderStatus.UNKNOWN));

        assertThat(confirm().status()).isEqualTo(DonationOrderStatus.UNKNOWN);
    }

    /** 늦게 온 불확실·거절 결과라도 다른 경로가 이미 확정했으면 확정된 상태로 답한다. */
    @Test
    void lateResultsAnswerWithTheStateSettledElsewhere() { // DN-T011, ④ 조건 2
        claimed();
        given(gateway.approve(any())).willReturn(new PaymentApprovalResult.Uncertain("timeout"));
        given(settlement.settleUncertain(orderId)).willReturn(order(DonationOrderStatus.COMPLETED));
        assertThat(confirm().status()).isEqualTo(DonationOrderStatus.COMPLETED);

        claimed();
        given(gateway.approve(any())).willReturn(new PaymentApprovalResult.Rejected("REJECT_CARD_COMPANY"));
        given(settlement.settleRejected(any(), any())).willReturn(order(DonationOrderStatus.COMPLETED));
        assertThat(confirm().status()).isEqualTo(DonationOrderStatus.COMPLETED);
    }

    // ---- 저장 실패 ----

    @Test
    void failureToStoreAnyResultIsReportedAsApproving(CapturedOutput output) { // DN-T043
        RuntimeException failure = new DataAccessResourceFailureException("row contains " + KEY);
        given(settlement.settleApproved(any(), any())).willThrow(failure);
        given(settlement.settleRejected(any(), any())).willThrow(failure);
        given(settlement.settleUncertain(any())).willThrow(failure);

        for (PaymentApprovalResult result : new PaymentApprovalResult[] {new PaymentApprovalResult.Approved(payment()),
                new PaymentApprovalResult.Rejected("REJECT_CARD_COMPANY"), new PaymentApprovalResult.Uncertain("x")}) {
            claimed();
            given(gateway.approve(any())).willReturn(result);
            assertThat(confirm().status()).isEqualTo(DonationOrderStatus.APPROVING);
        }

        assertThat(output).contains("ERROR").contains(orderId.toString())
                .contains("DataAccessResourceFailureException").doesNotContain(KEY);
    }

    @Test
    void databaseFailureWhileClaimingIsNotHidden() { // DN-T043
        stored(order(DonationOrderStatus.PENDING));
        DataAccessResourceFailureException failure = new DataAccessResourceFailureException("down");
        given(orders.claimApproval(orderId, DONOR, KEY, NOW)).willThrow(failure);

        assertThatThrownBy(this::confirm).isSameAs(failure);

        verifyNoInteractions(gateway, settlement);
    }

    @Test
    void failureToCommitTheClaimDoesNotCallTheGateway() { // DN-T043
        claimed();
        DataAccessResourceFailureException failure = new DataAccessResourceFailureException("commit");
        org.mockito.BDDMockito.willThrow(failure).given(transactions).commit(any());

        assertThatThrownBy(this::confirm).isSameAs(failure);

        verifyNoInteractions(gateway, settlement);
    }

    @Test
    void commandDoesNotPrintThePaymentKey() { // DN-T034
        assertThat(new DonationConfirmCommand(orderId, DONOR, KEY, 5_000L).toString()).doesNotContain(KEY);
    }
}
