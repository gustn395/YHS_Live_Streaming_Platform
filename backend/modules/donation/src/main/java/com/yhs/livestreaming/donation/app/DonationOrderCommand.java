package com.yhs.livestreaming.donation.app;

import java.util.UUID;

/**
 * 후원 주문 생성 요청. 비어 있을 수 있는 값은 입력 계층이 검증하지 않은 값이고, 예상 회원 일치 뒤에 유스케이스가 판정한다(DN-D024 (3)).
 *
 * @param donorId          인증 주체의 memberId. 후원자는 이 값으로만 정한다
 * @param expectedMemberId 화면이 보여 준 회원의 memberId. 비교에만 쓴다
 */
public record DonationOrderCommand(long donorId, long expectedMemberId, Long broadcastId, Long amount, String message,
                                   UUID clientRequestId) {
}
