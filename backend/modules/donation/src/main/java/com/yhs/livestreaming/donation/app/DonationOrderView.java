package com.yhs.livestreaming.donation.app;

import com.yhs.livestreaming.donation.domain.DonationOrder;
import com.yhs.livestreaming.donation.domain.DonationOrderStatus;
import java.time.Instant;
import java.util.UUID;

/** 후원자에게 보여 주는 주문(DN-D024 (2)). {@code status}는 만료를 반영한 값이다(DN-D020 (3)). */
public record DonationOrderView(UUID orderId, long broadcastId, long amount, String message, DonationOrderStatus status,
                                Instant expiresAt, Instant createdAt) {

    static DonationOrderView of(DonationOrder order, Instant now) {
        return new DonationOrderView(order.getOrderId(), order.getBroadcastId(), order.getAmount(), order.getMessage(),
                order.statusAt(now), order.getExpiresAt(), order.getCreatedAt());
    }
}
