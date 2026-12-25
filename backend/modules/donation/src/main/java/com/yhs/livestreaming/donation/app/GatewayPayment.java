package com.yhs.livestreaming.donation.app;

import java.time.Instant;

/**
 * PG가 돌려준 결제. 카드 정보 등 판정에 쓰지 않는 값은 담지 않는다(DN-D003 (5)).
 *
 * @param totalAmount     PG가 돌려준 총 결제 금액. KRW는 정수 원이고 취소해도 바뀌지 않는다
 * @param balanceAmount   취소하고 남은 금액. 응답에 없거나 정수가 아니면 null이다
 * @param approvedAt      PG 승인 시각. 응답에 없거나 읽을 수 없으면 null이다
 * @param immediateMethod 승인 즉시 결제가 끝나는 결제수단임을 확인했는지(DN-D036 (2)). 결제수단이 없거나 모르는 값이면 거짓이다
 */
public record GatewayPayment(String paymentKey, String orderId, GatewayPaymentStatus status, long totalAmount,
                             String currency, Long balanceAmount, Instant approvedAt, boolean immediateMethod) {

    /** 로그에 {@code paymentKey}가 남지 않게 한다. */
    @Override
    public String toString() {
        return "GatewayPayment[orderId=" + orderId + ", status=" + status + ", totalAmount=" + totalAmount
                + ", currency=" + currency + ", balanceAmount=" + balanceAmount + ", approvedAt=" + approvedAt
                + ", immediateMethod=" + immediateMethod + "]";
    }
}
