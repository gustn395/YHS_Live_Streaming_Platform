package com.yhs.livestreaming.donation.app;

import java.time.Instant;

/**
 * 주문에 저장된 조회 예약(DN-D055).
 *
 * @param firstReceivedAt 이 예약의 첫 수신 시각. 재시도 기한의 기준이다
 * @param allowedAt       다음 예약 조회를 시작할 수 있는 시각
 * @param receiptNo       수신할 때마다 1씩 느는 번호
 * @param nextLookupAt    다음 정기 조회 시각. 정기 조회가 없으면 null
 * @param completedAt     후원 확정 시각. UNKNOWN 주문이면 null
 */
public record LookupRequest(Instant firstReceivedAt, Instant allowedAt, long receiptNo, Instant nextLookupAt,
                            Instant completedAt) {
}
