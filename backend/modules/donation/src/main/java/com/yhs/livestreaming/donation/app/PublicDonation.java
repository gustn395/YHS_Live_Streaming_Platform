package com.yhs.livestreaming.donation.app;

import java.time.Instant;

/**
 * 공개 후원 한 건(DN-D050 (1)).
 *
 * @param donorId     닉네임 조회에만 쓴다. 응답에 내보내지 않는다(DN-D053)
 * @param message     없으면 null
 * @param completedAt 후원 확정 시각(DN-D030 (2)). DB 정밀도(마이크로초) 그대로다
 */
public record PublicDonation(long donationId, long donorId, long amount, String message, Instant completedAt) {
}
