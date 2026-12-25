package com.yhs.livestreaming.donation.app;

import java.util.UUID;

/** 전달하지 않고 FAILED로 끝낸 Outbox 행. */
public record EndedDelivery(UUID eventId, OutboxFailureReason reason) {
}
