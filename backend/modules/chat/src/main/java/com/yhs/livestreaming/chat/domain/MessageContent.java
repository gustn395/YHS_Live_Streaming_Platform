package com.yhs.livestreaming.chat.domain;

import com.yhs.livestreaming.chat.domain.InvalidMessageContentException.Reason;

/**
 * 메시지 본문(CH-D006). 입력 규칙의 유일한 구현이다. STOMP 등 입력 계층은 {@link #of}를 부를 뿐 같은 규칙을 다시 구현하지 않는다.
 *
 * <p>순서: (1) 원본 입력 전체에서 제어 문자(유니코드 Cc, 개행 포함)와 짝이 없는 surrogate를 거부한다. 앞뒤 공백 제거가 이 문자들을
 * 지워 검사를 우회하지 않도록 제거 전에 검사한다. (2) {@link String#strip()}으로 앞뒤 공백을 지운다. (3) 빈 값을 거부한다. (4) 코드
 * 포인트로 세어 {@value #MAX_CODE_POINTS}를 넘으면 거부한다(PostgreSQL {@code VARCHAR(300)}과 같은 단위).
 *
 * @param value 정규화한 본문
 */
public record MessageContent(String value) {

    /** 본문 최대 길이(코드 포인트). DB 컬럼 {@code content VARCHAR(300)}과 같다. */
    public static final int MAX_CODE_POINTS = 300;

    /**
     * 정규화를 마친 값만 받는다. 생성자를 직접 불러 규칙을 우회하지 못하도록 같은 검사를 하고, 앞뒤 공백이 남은 값은
     * {@link Reason#NOT_NORMALIZED}로 거부한다. 사용자 입력은 {@link #of}로 만든다.
     */
    public MessageContent {
        if (!normalize(value).equals(value)) {
            throw new InvalidMessageContentException(Reason.NOT_NORMALIZED);
        }
    }

    /** 사용자 입력을 규칙대로 정규화해 만든다. */
    public static MessageContent of(String raw) {
        return new MessageContent(normalize(raw));
    }

    private static String normalize(String raw) {
        if (raw == null) {
            throw new InvalidMessageContentException(Reason.BLANK);
        }
        rejectControlCharactersAndUnpairedSurrogates(raw);
        String stripped = raw.strip();
        if (stripped.isEmpty()) {
            throw new InvalidMessageContentException(Reason.BLANK);
        }
        if (stripped.codePointCount(0, stripped.length()) > MAX_CODE_POINTS) {
            throw new InvalidMessageContentException(Reason.TOO_LONG);
        }
        return stripped;
    }

    private static void rejectControlCharactersAndUnpairedSurrogates(String raw) {
        int i = 0;
        while (i < raw.length()) {
            char c = raw.charAt(i);
            if (Character.isHighSurrogate(c)) {
                if (i + 1 >= raw.length() || !Character.isLowSurrogate(raw.charAt(i + 1))) {
                    throw new InvalidMessageContentException(Reason.MALFORMED_SURROGATE);
                }
                i += 2; // 보조 평면 문자는 Cc가 아니다
                continue;
            }
            if (Character.isLowSurrogate(c)) {
                throw new InvalidMessageContentException(Reason.MALFORMED_SURROGATE);
            }
            if (Character.getType(c) == Character.CONTROL) {
                throw new InvalidMessageContentException(Reason.CONTROL_CHARACTER);
            }
            i++;
        }
    }
}
