package com.yhs.livestreaming.comment.domain;

import com.yhs.livestreaming.comment.domain.InvalidCommentContentException.Reason;

/**
 * 댓글 본문(CM-D008). 입력 규칙의 유일한 구현이며 작성·수정이 함께 쓴다. 입력 계층은 {@link #of}를 부를 뿐 같은 규칙을 다시 구현하지 않는다.
 *
 * <p>순서: (1) 원본 입력 전체에서 개행·탭이 아닌 제어 문자(유니코드 Cc)와 짝이 없는 surrogate를 거부한다. 앞뒤 공백 제거가 이 문자들을
 * 지워 검사를 우회하지 않도록 먼저 검사한다. 서식 문자(Cf)는 결합 이모지(ZWJ)를 위해 허용한다. (2) 개행을 {@code \n}으로 통일하고
 * {@link String#strip()}으로 앞뒤 공백을 지운다. (3) 공백류·서식 문자만 있으면 거부한다. (4) 코드 포인트로 세어
 * {@value #MAX_CODE_POINTS}를 넘으면 거부한다(PostgreSQL {@code VARCHAR(1000)}과 같은 단위).
 *
 * @param value 정규화한 본문
 */
public record CommentContent(String value) {

    /** 본문 최대 길이(코드 포인트). DB 컬럼 {@code content VARCHAR(1000)}과 같다. */
    public static final int MAX_CODE_POINTS = 1000;

    /** 정규화를 마친 값만 받는다. 생성자를 직접 불러 규칙을 우회하지 못한다. 사용자 입력은 {@link #of}로 만든다. */
    public CommentContent {
        if (!normalize(value).equals(value)) {
            throw new InvalidCommentContentException(Reason.NOT_NORMALIZED);
        }
    }

    /** 사용자 입력을 규칙대로 정규화해 만든다. */
    public static CommentContent of(String raw) {
        return new CommentContent(normalize(raw));
    }

    private static String normalize(String raw) {
        if (raw == null) {
            throw new InvalidCommentContentException(Reason.BLANK);
        }
        raw.codePoints().forEach(CommentContent::rejectForbidden);
        String normalized = raw.replace("\r\n", "\n").replace('\r', '\n').strip();
        if (normalized.codePoints().allMatch(CommentContent::isInvisible)) { // 빈 문자열도 참이다
            throw new InvalidCommentContentException(Reason.BLANK);
        }
        if (normalized.codePointCount(0, normalized.length()) > MAX_CODE_POINTS) {
            throw new InvalidCommentContentException(Reason.TOO_LONG);
        }
        return normalized;
    }

    private static void rejectForbidden(int codePoint) {
        int type = Character.getType(codePoint);
        if (type == Character.SURROGATE) { // codePoints()는 짝이 맞는 surrogate를 합치므로 남은 것은 짝이 없다
            throw new InvalidCommentContentException(Reason.MALFORMED_SURROGATE);
        }
        if (type == Character.CONTROL && codePoint != '\n' && codePoint != '\r' && codePoint != '\t') {
            throw new InvalidCommentContentException(Reason.CONTROL_CHARACTER);
        }
    }

    /** 공백류이거나 서식 문자(Cf)인지. {@code isSpaceChar}는 {@code strip()}이 지우지 않는 NBSP 등을 잡는다. */
    private static boolean isInvisible(int codePoint) {
        return Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint)
                || Character.getType(codePoint) == Character.FORMAT;
    }
}
