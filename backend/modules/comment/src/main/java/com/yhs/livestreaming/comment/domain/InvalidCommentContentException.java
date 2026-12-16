package com.yhs.livestreaming.comment.domain;

/**
 * 댓글 본문이 입력 규칙(CM-D008)을 어겼을 때 던진다. 응답 형식·오류 코드로 바꾸는 일은 입력 계층이 한다(CM-D013).
 * 메시지에 입력 원문을 넣지 않는다.
 */
public class InvalidCommentContentException extends RuntimeException {

    /** 거부 사유. */
    public enum Reason {
        /** 개행({@code \n}·{@code \r})·탭이 아닌 제어 문자(유니코드 Cc)가 있다. */
        CONTROL_CHARACTER,
        /** 짝이 없는 surrogate가 있다. */
        MALFORMED_SURROGATE,
        /** 값이 없거나 공백류·서식 문자(Cf)만 있다. */
        BLANK,
        /** 정규화한 값의 코드 포인트가 최대 길이를 넘는다. */
        TOO_LONG,
        /** 정규화하지 않은 값으로 생성자를 직접 불렀다. 사용자 입력이 아니라 호출 코드의 오류다. */
        NOT_NORMALIZED
    }

    private final Reason reason;

    public InvalidCommentContentException(Reason reason) {
        super("댓글 본문 입력 규칙 위반: " + reason);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
