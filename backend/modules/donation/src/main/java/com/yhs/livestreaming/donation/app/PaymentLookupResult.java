package com.yhs.livestreaming.donation.app;

/** 결제 조회 한 번의 판정(DN-D017). */
public sealed interface PaymentLookupResult {

    record Found(GatewayPayment payment) implements PaymentLookupResult {
    }

    /** 결제 상태를 알 수 없음. PG가 결제를 찾지 못한 경우도 포함한다. */
    record Uncertain(String reason) implements PaymentLookupResult {
    }

    /** PG 장애로 조회하지 못함: 연결 오류·타임아웃·5xx·요청 제한. 다른 주문을 조회해도 같을 가능성이 크다(DN-D031 (3)). */
    record Unavailable(String reason) implements PaymentLookupResult {
    }
}
