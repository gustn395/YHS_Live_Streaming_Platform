package com.yhs.livestreaming.donation.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.yhs.livestreaming.donation.app.api.DonationCompletedEvent;
import com.yhs.livestreaming.donation.domain.Donation;
import com.yhs.livestreaming.donation.domain.DonationAmount;
import com.yhs.livestreaming.donation.domain.DonationMessage;
import com.yhs.livestreaming.donation.domain.DonationOrder;
import com.yhs.livestreaming.donation.domain.DonationOrderStatus;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.util.ReflectionTestUtils;

/** 공통 후원 확정 로직(DN-D027·DN-D030). 조건부 전이와 원자성은 저장소·app 테스트가 실제 DB로 본다. */
@ExtendWith(OutputCaptureExtension.class)
class DonationSettlementServiceTest {

    private static final String KEY = "tgen_payment-key-1";
    private static final UUID ORDER_ID = UUID.fromString("7d3c2f0e-5b1a-4c8d-9e6f-0a1b2c3d4e5f");
    private static final Instant NOW = Instant.parse("2026-12-24T08:00:00.123456Z");

    private final DonationOrderRepository orders = mock(DonationOrderRepository.class);
    private final DonationRepository donations = mock(DonationRepository.class);
    private final DonationOutboxRepository outbox = mock(DonationOutboxRepository.class);
    private final Clock clock = mock(Clock.class);
    private final DonationSettlementService service = new DonationSettlementService(orders, donations, outbox, clock);

    DonationSettlementServiceTest() {
        // 부를 때마다 다른 시각. 두 번 읽으면 완료 시각과 이벤트 시각이 달라진다
        given(clock.instant()).willReturn(NOW.plusNanos(789), NOW.plusSeconds(1), NOW.plusSeconds(2));
    }

    private static DonationOrder order(DonationOrderStatus status) {
        DonationOrder order = DonationOrder.place(ORDER_ID, UUID.randomUUID(), 7, 42, 9, new DonationAmount(5_000),
                DonationMessage.of("응원"), NOW, Duration.ofMinutes(30));
        ReflectionTestUtils.setField(order, "id", 3L);
        ReflectionTestUtils.setField(order, "status", status);
        ReflectionTestUtils.setField(order, "paymentKey", KEY);
        return order;
    }

    private void stored(DonationOrderStatus before, DonationOrderStatus after) {
        given(orders.findByOrderId(ORDER_ID)).willReturn(Optional.of(order(before)), Optional.of(order(after)));
    }

    private static GatewayPayment payment(String key, String orderId, long amount, String currency) {
        return new GatewayPayment(key, orderId, GatewayPaymentStatus.DONE, amount, currency, null, null, false);
    }

    private static GatewayPayment matching() {
        return payment(KEY, ORDER_ID.toString(), 5_000, "KRW");
    }

    @Test
    void confirmsTheDonationAndTheEventWithOneTimestamp() { // DN-T008, DN-T045
        stored(DonationOrderStatus.APPROVING, DonationOrderStatus.COMPLETED);
        given(orders.complete(ORDER_ID, NOW.plus(Duration.ofDays(1)), NOW)).willReturn(true);
        given(donations.append(any())).willAnswer(call -> {
            Donation donation = call.getArgument(0);
            ReflectionTestUtils.setField(donation, "id", 11L);
            return donation;
        });

        assertThat(service.settleApproved(ORDER_ID, matching()).getStatus()).isEqualTo(DonationOrderStatus.COMPLETED);

        ArgumentCaptor<Donation> donation = ArgumentCaptor.forClass(Donation.class);
        verify(donations).append(donation.capture());
        assertThat(donation.getValue().getOrderPk()).isEqualTo(3);
        assertThat(donation.getValue().getCompletedAt()).isEqualTo(NOW);
        ArgumentCaptor<DonationCompletedEvent> event = ArgumentCaptor.forClass(DonationCompletedEvent.class);
        verify(outbox).append(event.capture());
        assertThat(event.getValue()).isEqualTo(new DonationCompletedEvent(event.getValue().eventId(), 11, ORDER_ID, 7, 42,
                9, 5_000, "응원", NOW));
        assertThat(event.getValue().eventId()).isNotNull();
        verify(clock, times(1)).instant();
    }

    @ParameterizedTest
    @EnumSource(value = DonationOrderStatus.class, names = {"COMPLETED", "REFUNDED"})
    void anOrderSettledElsewhereIsNotConfirmedAgain(DonationOrderStatus settled) { // DN-T011, ④ 조건 2
        stored(DonationOrderStatus.APPROVING, settled);

        assertThat(service.settleApproved(ORDER_ID, matching()).getStatus()).isEqualTo(settled);

        verifyNoInteractions(donations, outbox);
    }

    static Stream<GatewayPayment> mismatches() {
        return Stream.of(payment("other-secret-key", ORDER_ID.toString(), 5_000, "KRW"),
                payment(KEY, UUID.randomUUID().toString(), 5_000, "KRW"),
                payment(KEY, ORDER_ID.toString(), 5_001, "KRW"),
                payment(KEY, ORDER_ID.toString(), 5_000, "USD"));
    }

    @ParameterizedTest
    @MethodSource("mismatches")
    void aResultThatDoesNotMatchTheOrderBecomesUnknown(GatewayPayment payment, CapturedOutput output) { // DN-T009
        stored(DonationOrderStatus.APPROVING, DonationOrderStatus.UNKNOWN);

        assertThat(service.settleApproved(ORDER_ID, payment).getStatus()).isEqualTo(DonationOrderStatus.UNKNOWN);

        verify(orders).markApprovingUnknown(ORDER_ID, NOW);
        verify(orders, never()).complete(any(), any(), any());
        verifyNoInteractions(donations, outbox);
        assertThat(output).contains("ERROR").contains(ORDER_ID.toString()).doesNotContain(KEY)
                .doesNotContain("other-secret-key");
    }

    @Test
    void aMismatchDoesNotUndoACompletedOrder() { // DN-T009
        stored(DonationOrderStatus.COMPLETED, DonationOrderStatus.COMPLETED);

        assertThat(service.settleApproved(ORDER_ID, payment(KEY, ORDER_ID.toString(), 1, "KRW")).getStatus())
                .isEqualTo(DonationOrderStatus.COMPLETED);
        verifyNoInteractions(donations, outbox);
    }

    @ParameterizedTest
    @EnumSource(value = GatewayPaymentStatus.class, mode = EnumSource.Mode.EXCLUDE, names = "DONE")
    void onlyADonePaymentCanConfirm(GatewayPaymentStatus status) { // 대사가 조회 결과를 그대로 넘기는 실수를 막는다
        assertThatThrownBy(() -> service.settleApproved(ORDER_ID,
                new GatewayPayment(KEY, ORDER_ID.toString(), status, 5_000, "KRW", null, null, false)))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(orders, donations, outbox);
    }

    @Test
    void rejectionAndUncertaintyReturnTheLatestOrder() { // DN-T013, DN-T014
        given(orders.findByOrderId(ORDER_ID)).willReturn(Optional.of(order(DonationOrderStatus.FAILED)),
                Optional.of(order(DonationOrderStatus.COMPLETED)));

        assertThat(service.settleRejected(ORDER_ID, "REJECT_CARD_COMPANY").getStatus())
                .isEqualTo(DonationOrderStatus.FAILED);
        assertThat(service.settleUncertain(ORDER_ID).getStatus()).isEqualTo(DonationOrderStatus.COMPLETED);

        verify(orders).failApproving(ORDER_ID, "REJECT_CARD_COMPANY", NOW);
        verify(orders).markApprovingUnknown(ORDER_ID, NOW.plusSeconds(1));
        verifyNoInteractions(donations, outbox);
    }
}
