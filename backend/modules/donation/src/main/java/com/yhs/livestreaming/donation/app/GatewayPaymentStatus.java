package com.yhs.livestreaming.donation.app;

/** PG의 결제 상태(Toss Payment 객체 {@code status}). 서버의 주문 상태와 다르다. */
public enum GatewayPaymentStatus {
    READY,
    IN_PROGRESS,
    WAITING_FOR_DEPOSIT,
    DONE,
    CANCELED,
    PARTIAL_CANCELED,
    ABORTED,
    EXPIRED
}
