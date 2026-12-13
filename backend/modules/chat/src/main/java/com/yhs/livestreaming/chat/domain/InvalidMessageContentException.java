package com.yhs.livestreaming.chat.domain;

/**
 * 메시지 본문이 입력 규칙(CH-D006)을 어겼을 때 던진다. 사용자 응답 형식·오류 코드로 바꾸는 일은 전송 계층(CH-BE-04, CH-U16)이 한다.
 * 메시지에 입력 원문을 넣지 않는다.
 */
public class InvalidMessageContentException extends RuntimeException {

    /** 거부 사유. */
    public enum Reason {
        /** 제어 문자(유니코드 Cc, 개행 포함)가 있다. */
        CONTROL_CHARACTER,
        /** 짝이 없는 surrogate가 있다. */
        MALFORMED_SURROGATE,
        /** 없거나 앞뒤 공백을 지운 뒤 비어 있다. */
        BLANK,
        /** 앞뒤 공백을 지운 뒤 코드 포인트가 최대 길이를 넘는다. */
        TOO_LONG,
        /** 정규화하지 않은 값(앞뒤 공백 남음)으로 생성자를 직접 불렀다. 사용자 입력이 아니라 호출 코드의 오류다. */
        NOT_NORMALIZED
    }

    private final Reason reason;

    public InvalidMessageContentException(Reason reason) {
        super("메시지 본문 입력 규칙 위반: " + reason);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
