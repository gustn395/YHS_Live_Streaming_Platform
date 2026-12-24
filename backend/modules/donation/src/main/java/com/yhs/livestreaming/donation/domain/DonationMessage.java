package com.yhs.livestreaming.donation.domain;

import com.yhs.livestreaming.donation.domain.InvalidDonationMessageException.Reason;
import java.util.Objects;

/**
 * 후원 메시지(DN-D021). 입력 규칙의 유일한 구현이다. 문자 검사·공백 제거·길이 단위는 채팅(CH-D006)과 같지만 Chat 코드를 참조하지 않고,
 * 메시지가 없어도 된다는 점이 다르다.
 *
 * <p>순서: (1) 원본 입력 전체에서 제어 문자(유니코드 Cc, 개행 포함)와 짝이 없는 surrogate를 거부한다. (2) {@link String#strip()}으로 앞뒤
 * 공백을 지운다. (3) 남은 코드 포인트가 모두 공백({@link Character#isWhitespace}·{@link Character#isSpaceChar})이나 서식 문자(Cf)면 메시지
 * 없음이다. (4) {@value #MAX_CODE_POINTS} 코드 포인트를 넘으면 거부한다(PostgreSQL {@code VARCHAR(300)}과 같은 단위).
 *
 * @param value 정리한 메시지. 없으면 null
 */
public record DonationMessage(String value) {

    /** 최대 길이(코드 포인트). DB 컬럼 {@code message VARCHAR(300)}과 같다. */
    public static final int MAX_CODE_POINTS = 300;

    /** 정리를 마친 값만 받는다. 사용자 입력은 {@link #of}로 만든다. */
    public DonationMessage {
        if (!Objects.equals(normalize(value), value)) {
            throw new InvalidDonationMessageException(Reason.NOT_NORMALIZED);
        }
    }

    /** 사용자 입력을 규칙대로 정리해 만든다. */
    public static DonationMessage of(String raw) {
        return new DonationMessage(normalize(raw));
    }

    private static String normalize(String raw) {
        if (raw == null) {
            return null;
        }
        rejectControlCharactersAndUnpairedSurrogates(raw);
        String stripped = raw.strip();
        if (stripped.codePoints().allMatch(DonationMessage::isInvisible)) {
            return null;
        }
        if (stripped.codePointCount(0, stripped.length()) > MAX_CODE_POINTS) {
            throw new InvalidDonationMessageException(Reason.TOO_LONG);
        }
        return stripped;
    }

    private static boolean isInvisible(int codePoint) {
        return Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint)
                || Character.getType(codePoint) == Character.FORMAT;
    }

    /** {@link String#codePoints()}는 짝이 없는 surrogate만 surrogate 값 그대로 내보낸다. */
    private static void rejectControlCharactersAndUnpairedSurrogates(String raw) {
        raw.codePoints().forEach(codePoint -> {
            int type = Character.getType(codePoint);
            if (type == Character.SURROGATE) {
                throw new InvalidDonationMessageException(Reason.MALFORMED_SURROGATE);
            }
            if (type == Character.CONTROL) {
                throw new InvalidDonationMessageException(Reason.CONTROL_CHARACTER);
            }
        });
    }
}
