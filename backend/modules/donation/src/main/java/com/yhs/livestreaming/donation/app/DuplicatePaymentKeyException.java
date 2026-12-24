package com.yhs.livestreaming.donation.app;

/** 다른 주문이 이미 쓴 {@code paymentKey}다(DN-D026 (3)). 값은 담지 않는다. */
public class DuplicatePaymentKeyException extends RuntimeException {

    public DuplicatePaymentKeyException() {
        super("이미 다른 주문에 쓴 paymentKey");
    }
}
