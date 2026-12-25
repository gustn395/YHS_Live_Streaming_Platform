package com.yhs.livestreaming.donation.app;

import java.time.Instant;
import java.util.UUID;

/**
 * 전달할 때가 된 Outbox 행.
 *
 * @param attemptCount 지금까지 시작한 시도 수
 * @param createdAt    전달 기한의 기준(DN-D044 (3))
 */
public record DueDelivery(UUID eventId, int attemptCount, Instant createdAt) {
}
