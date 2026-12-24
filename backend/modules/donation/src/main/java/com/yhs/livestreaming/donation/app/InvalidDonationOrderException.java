package com.yhs.livestreaming.donation.app;

import java.util.List;

/** 주문 생성·승인 입력이 규칙을 어겼다. 어긴 항목을 모두 담고 입력 원문은 담지 않는다. */
public class InvalidDonationOrderException extends RuntimeException {

    /** 어긴 규칙. 사용자 문구와 필드 이름은 입력 계층이 정한다. */
    public enum Violation {
        BROADCAST_ID_INVALID,
        AMOUNT_MISSING,
        AMOUNT_OUT_OF_RANGE,
        CLIENT_REQUEST_ID_MISSING,
        MESSAGE_CONTROL_CHARACTER,
        MESSAGE_MALFORMED,
        MESSAGE_TOO_LONG,
        PAYMENT_KEY_MISSING,
        PAYMENT_KEY_MALFORMED
    }

    private final List<Violation> violations;

    public InvalidDonationOrderException(List<Violation> violations) {
        super("후원 주문 입력 규칙 위반: " + violations);
        this.violations = List.copyOf(violations);
    }

    public List<Violation> violations() {
        return violations;
    }
}
