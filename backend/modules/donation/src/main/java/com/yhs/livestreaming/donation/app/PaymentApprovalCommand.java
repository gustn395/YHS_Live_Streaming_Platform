package com.yhs.livestreaming.donation.app;

/**
 * 승인 요청. 금액은 클라이언트 값이 아니라 서버에 저장된 주문 금액(KRW 정수)이다(DN-D006 (2)).
 *
 * @param orderId 외부 주문 식별자(DN-D003)
 */
public record PaymentApprovalCommand(String paymentKey, String orderId, long amount) {

    /** 로그에 {@code paymentKey}가 남지 않게 한다. */
    @Override
    public String toString() {
        return "PaymentApprovalCommand[orderId=" + orderId + ", amount=" + amount + "]";
    }
}
