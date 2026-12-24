package com.yhs.livestreaming.donation.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.test.util.ReflectionTestUtils;

/** 주문 조회·결제 포기 유스케이스(DN-D020·DN-D024, DN-T006·T007·T042의 서비스 수준). 조건부 UPDATE는 저장소 테스트가 실제 DB로 본다. */
class DonationOrderServiceTest {

    private static final long DONOR = 42;
    private static final Instant NOW = Instant.parse("2026-12-24T08:00:00.123456Z");

    private final DonationOrderRepository orders = mock(DonationOrderRepository.class);
    /** 나노초가 있는 시각. 판정은 DB 정밀도(마이크로초)로 한다. */
    private final DonationOrderService service = new DonationOrderService(orders,
            Clock.fixed(NOW.plusNanos(789), ZoneOffset.UTC));

    private UUID stored(DonationOrderStatus status, Instant expiresAt) {
        UUID orderId = UUID.randomUUID();
        DonationOrder order = DonationOrder.place(orderId, UUID.randomUUID(), 7, DONOR, 9, new DonationAmount(5_000),
                DonationMessage.of(null), expiresAt.minus(Duration.ofMinutes(30)), Duration.ofMinutes(30));
        ReflectionTestUtils.setField(order, "status", status);
        given(orders.findByOrderIdAndDonor(orderId, DONOR)).willReturn(Optional.of(order));
        return orderId;
    }

    private static void assertCode(Throwable thrown, DonationErrorCode code) {
        assertThat(thrown).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.errorCode()).isEqualTo(code));
    }

    @Test
    void readingShowsAnExpiredPendingOrderAsExpiredWithoutWriting() {
        assertThat(service.get(stored(DonationOrderStatus.PENDING, NOW.plusNanos(1_000)), DONOR).status())
                .isEqualTo(DonationOrderStatus.PENDING);
        assertThat(service.get(stored(DonationOrderStatus.PENDING, NOW), DONOR).status())
                .isEqualTo(DonationOrderStatus.EXPIRED);
        verify(orders, never()).cancelPending(any(), anyLong(), any());
    }

    @Test
    void ordersThatAreMissingOrBelongToAnotherMemberAreNotFound() {
        UUID othersOrder = stored(DonationOrderStatus.PENDING, NOW.plusSeconds(60));

        assertCode(catchThrowable(() -> service.get(othersOrder, DONOR + 1)), DonationErrorCode.ORDER_NOT_FOUND);
        assertCode(catchThrowable(() -> service.get(UUID.randomUUID(), DONOR)), DonationErrorCode.ORDER_NOT_FOUND);
    }

    /** 조건부 UPDATE가 0건인 이유를 판정할 때도 소유자를 확인한다. */
    @Test
    void cancellingAMissingOrAnotherMembersOrderIsNotFound() {
        for (DonationOrderStatus status : DonationOrderStatus.values()) {
            UUID othersOrder = stored(status, NOW.plusSeconds(60));
            assertCode(catchThrowable(() -> service.cancel(othersOrder, DONOR + 1)), DonationErrorCode.ORDER_NOT_FOUND);
        }
        assertCode(catchThrowable(() -> service.cancel(UUID.randomUUID(), DONOR)), DonationErrorCode.ORDER_NOT_FOUND);
    }

    @Test
    void cancellingAPendingOrderReturnsTheCanceledOrder() {
        UUID orderId = stored(DonationOrderStatus.CANCELED, NOW.plusSeconds(60)); // UPDATE 뒤 다시 읽은 값
        given(orders.cancelPending(orderId, DONOR, NOW)).willReturn(true);

        assertThat(service.cancel(orderId, DONOR).status()).isEqualTo(DonationOrderStatus.CANCELED);
    }

    /** UPDATE가 잠금을 기다리는 동안 만료 시각이 된 경우. */
    @Test
    void anOrderThatExpiresDuringTheUpdateCannotBeCanceled() {
        UUID orderId = stored(DonationOrderStatus.CANCELED, NOW);
        given(orders.cancelPending(orderId, DONOR, NOW)).willReturn(true);

        assertCode(catchThrowable(() -> service.cancel(orderId, DONOR)), DonationErrorCode.ORDER_NOT_CANCELABLE);
    }

    @Test
    void cancellingAgainSucceedsEvenAfterTheExpiry() {
        assertThat(service.cancel(stored(DonationOrderStatus.CANCELED, NOW.plusSeconds(60)), DONOR).status())
                .isEqualTo(DonationOrderStatus.CANCELED);
        assertThat(service.cancel(stored(DonationOrderStatus.CANCELED, NOW.minusSeconds(60)), DONOR).status())
                .isEqualTo(DonationOrderStatus.CANCELED);
    }

    @ParameterizedTest
    @EnumSource(value = DonationOrderStatus.class, mode = EnumSource.Mode.EXCLUDE, names = {"PENDING", "CANCELED"})
    void ordersInOtherStatusesCannotBeCanceled(DonationOrderStatus status) {
        UUID orderId = stored(status, NOW.plusSeconds(60));
        assertCode(catchThrowable(() -> service.cancel(orderId, DONOR)), DonationErrorCode.ORDER_NOT_CANCELABLE);
    }

    @Test
    void expiredPendingOrderCannotBeCanceled() {
        UUID orderId = stored(DonationOrderStatus.PENDING, NOW);
        assertCode(catchThrowable(() -> service.cancel(orderId, DONOR)), DonationErrorCode.ORDER_NOT_CANCELABLE);
    }
}
