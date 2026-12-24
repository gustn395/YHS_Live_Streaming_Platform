package com.yhs.livestreaming.donation.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** DN-T001·T004·T039·T042의 도메인 규칙(DN-D004·DN-D020·DN-D023). */
class DonationOrderTest {

    private static final UUID ORDER = UUID.fromString("0b9f8a1e-7c55-4d0e-9a8f-1c2d3e4f5a6b");
    private static final UUID REQUEST = UUID.fromString("5d0c8a52-2f0b-4b52-8d0e-6a3f1f0c9b11");
    private static final Instant NOW = Instant.parse("2026-12-24T08:00:00.123456789Z");
    private static final Instant EXPIRES = Instant.parse("2026-12-24T08:30:00.123456Z");

    private static DonationOrder order(String message) {
        return DonationOrder.place(ORDER, REQUEST, 7, 42, 9, new DonationAmount(5_000), DonationMessage.of(message), NOW,
                Duration.ofMinutes(30));
    }

    @Test
    void newOrderIsPendingAndExpiresAfterTheTtlInDatabasePrecision() {
        DonationOrder order = order(" 응원합니다 ");

        assertThat(order.getOrderId()).isEqualTo(ORDER);
        assertThat(order.getClientRequestId()).isEqualTo(REQUEST);
        assertThat(order.getBroadcastId()).isEqualTo(7);
        assertThat(order.getDonorId()).isEqualTo(42);
        assertThat(order.getRecipientId()).isEqualTo(9);
        assertThat(order.getAmount()).isEqualTo(5_000);
        assertThat(order.getMessage()).isEqualTo("응원합니다");
        assertThat(order.getStatus()).isEqualTo(DonationOrderStatus.PENDING);
        assertThat(order.getExpiresAt()).isEqualTo(EXPIRES);
    }

    @Test
    void pendingOrderIsExpiredFromTheExactExpiryInstant() {
        DonationOrder order = order(null);

        assertThat(order.statusAt(EXPIRES.minusNanos(1_000))).isEqualTo(DonationOrderStatus.PENDING);
        assertThat(order.statusAt(EXPIRES)).isEqualTo(DonationOrderStatus.EXPIRED);
        assertThat(order.statusAt(EXPIRES.plusNanos(1_000))).isEqualTo(DonationOrderStatus.EXPIRED);
        assertThat(order.getStatus()).as("저장된 상태는 그대로다").isEqualTo(DonationOrderStatus.PENDING);
    }

    @Test
    void sameRequestNeedsTheSameBroadcastAmountAndNormalizedMessage() {
        DonationOrder order = order("응원");

        assertThat(order.isSameRequest(7, new DonationAmount(5_000), DonationMessage.of(" 응원 "))).isTrue();
        assertThat(order.isSameRequest(8, new DonationAmount(5_000), DonationMessage.of("응원"))).isFalse();
        assertThat(order.isSameRequest(7, new DonationAmount(5_001), DonationMessage.of("응원"))).isFalse();
        assertThat(order.isSameRequest(7, new DonationAmount(5_000), DonationMessage.of("응원!"))).isFalse();
        assertThat(order.isSameRequest(7, new DonationAmount(5_000), DonationMessage.of(null))).isFalse();
        assertThat(order(null).isSameRequest(7, new DonationAmount(5_000), DonationMessage.of("  "))).isTrue();
    }

    @Test
    void ownBroadcastCannotBeDonatedTo() {
        assertThatThrownBy(() -> DonationOrder.place(ORDER, REQUEST, 7, 42, 42, new DonationAmount(5_000),
                DonationMessage.of(null), NOW, Duration.ofMinutes(30))).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @CsvSource({"999,false", "1000,true", "1000000,true", "1000001,false", "0,false", "-1000,false"})
    void amountIsBetweenOneThousandAndOneMillionWon(long won, boolean allowed) {
        assertThat(DonationAmount.isAllowed(won)).isEqualTo(allowed);
    }

    @ParameterizedTest
    @ValueSource(longs = {999, 1_000_001})
    void amountOutOfRangeCannotBeCreated(long won) {
        assertThatThrownBy(() -> new DonationAmount(won)).isInstanceOf(IllegalArgumentException.class);
    }
}
