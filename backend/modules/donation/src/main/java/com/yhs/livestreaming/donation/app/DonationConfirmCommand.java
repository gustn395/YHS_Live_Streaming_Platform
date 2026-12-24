package com.yhs.livestreaming.donation.app;

import java.util.UUID;

/**
 * 결제 승인 요청. {@code paymentKey}·{@code amount}는 화면이 보낸 값이라 저장된 주문과 비교하는 데만 쓴다.
 *
 * @param donorId 인증된 회원
 */
public record DonationConfirmCommand(UUID orderId, long donorId, String paymentKey, Long amount) {

    /** 로그에 {@code paymentKey}가 남지 않게 한다. */
    @Override
    public String toString() {
        return "DonationConfirmCommand[orderId=" + orderId + ", donorId=" + donorId + ", amount=" + amount + "]";
    }
}
