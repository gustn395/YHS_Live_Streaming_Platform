package com.yhs.livestreaming.donation.app;

/** 결제 조회 한 번의 판정(DN-D017). */
public sealed interface PaymentLookupResult {

    record Found(GatewayPayment payment) implements PaymentLookupResult {
    }

    /** 결제 상태를 알 수 없음. PG가 결제를 찾지 못한 경우도 포함한다. */
    record Uncertain(String reason) implements PaymentLookupResult {
    }
}
