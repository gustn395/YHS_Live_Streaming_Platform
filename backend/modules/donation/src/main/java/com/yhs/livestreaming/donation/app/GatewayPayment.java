package com.yhs.livestreaming.donation.app;

/**
 * PG가 돌려준 결제. 카드 정보 등 판정에 쓰지 않는 값은 담지 않는다(DN-D003 (5)).
 *
 * @param totalAmount PG가 돌려준 총 결제 금액. KRW는 정수 원이다
 */
public record GatewayPayment(String paymentKey, String orderId, GatewayPaymentStatus status, long totalAmount,
                             String currency) {

    /** 로그에 {@code paymentKey}가 남지 않게 한다. */
    @Override
    public String toString() {
        return "GatewayPayment[orderId=" + orderId + ", status=" + status + ", totalAmount=" + totalAmount
                + ", currency=" + currency + "]";
    }
}
