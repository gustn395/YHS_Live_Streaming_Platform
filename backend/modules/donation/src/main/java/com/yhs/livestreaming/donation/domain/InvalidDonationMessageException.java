package com.yhs.livestreaming.donation.domain;

/** 후원 메시지가 입력 규칙(DN-D021)을 어겼을 때 던진다. 예외 메시지에 입력 원문을 넣지 않는다. */
public class InvalidDonationMessageException extends RuntimeException {

    /** 거부 사유. */
    public enum Reason {
        /** 제어 문자(유니코드 Cc, 개행 포함)가 있다. */
        CONTROL_CHARACTER,
        /** 짝이 없는 surrogate가 있다. */
        MALFORMED_SURROGATE,
        /** 앞뒤 공백을 지운 뒤 코드 포인트가 최대 길이를 넘는다. */
        TOO_LONG,
        /** 정리하지 않은 값으로 생성자를 직접 불렀다. 사용자 입력이 아니라 호출 코드의 오류다. */
        NOT_NORMALIZED
    }

    private final Reason reason;

    public InvalidDonationMessageException(Reason reason) {
        super("후원 메시지 입력 규칙 위반: " + reason);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
