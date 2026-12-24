package com.yhs.livestreaming.donation.app;

/** 같은 후원자의 같은 {@code clientRequestId} 주문이 이미 있어 저장하지 못했다(DN-D023 (4)). 호출자는 롤백한 뒤 기존 주문을 다시 조회한다. */
public class DuplicateDonationRequestException extends RuntimeException {

    public DuplicateDonationRequestException() {
        super("duplicate donation request");
    }
}
