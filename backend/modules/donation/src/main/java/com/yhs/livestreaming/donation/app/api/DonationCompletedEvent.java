package com.yhs.livestreaming.donation.app.api;

import java.time.Instant;
import java.util.UUID;

/**
 * 후원 확정 이벤트의 페이로드 계약(DN-D013 (2)). 닉네임은 넣지 않는다. 필드나 뜻을 바꾸면 {@link #PAYLOAD_VERSION}을 올린다(DN-D030 (1)).
 *
 * @param orderId    외부 주문 식별자
 * @param message    없으면 null
 * @param occurredAt 서비스가 후원을 확정한 시각. PG 승인 시각이 아니다(DN-D030 (2))
 */
public record DonationCompletedEvent(UUID eventId, long donationId, UUID orderId, long broadcastId, long donorId,
                                     long recipientId, long amount, String message, Instant occurredAt) {

    /** 저장할 때 페이로드 밖의 열에 함께 적는 형식 버전. */
    public static final int PAYLOAD_VERSION = 1;
}
