package com.yhs.livestreaming.donation.app;

import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 공개 후원 목록의 위치(DN-D049). 이 확정 시각과 후원 ID 다음부터 읽는다. 문자열 형식은 {@code v1:{epoch 마이크로초}:{후원 ID}}를 패딩 없는
 * Base64url로 표기한 것이다. 담긴 값은 이미 공개된 값이라 서명하지 않는다.
 *
 * @param completedAt 마이크로초 정밀도. {@code long} 마이크로초로 나타낼 수 있는 시각은 모두 PostgreSQL {@code timestamptz} 범위 안이다
 */
public record DonationCursor(Instant completedAt, long donationId) {

    /** 디코딩 전에 검사하는 길이 상한. 정상 커서는 가장 길어도 56자다. */
    static final int MAX_LENGTH = 64;

    private static final Pattern FORMAT = Pattern.compile("v1:([0-9]+):([0-9]+)");
    private static final long MICROS_PER_SECOND = 1_000_000;

    /** @throws BusinessException 서버가 만들 수 없는 문자열이면 400 {@code COMMON_INVALID_INPUT} */
    static DonationCursor parse(String text) {
        if (text.isEmpty() || text.length() > MAX_LENGTH) {
            throw invalid();
        }
        DonationCursor cursor = decode(text);
        // 패딩, 남는 비트, 앞자리 0처럼 같은 값을 다르게 적은 문자열을 한 번에 거른다
        if (cursor.donationId < 1 || !cursor.encode().equals(text)) {
            throw invalid();
        }
        return cursor;
    }

    private static DonationCursor decode(String text) {
        try {
            Matcher content = FORMAT.matcher(
                    new String(Base64.getUrlDecoder().decode(text), StandardCharsets.ISO_8859_1));
            if (!content.matches()) {
                throw invalid();
            }
            long micros = Long.parseLong(content.group(1));
            Instant completedAt = Instant.ofEpochSecond(micros / MICROS_PER_SECOND, micros % MICROS_PER_SECOND * 1_000);
            return new DonationCursor(completedAt, Long.parseLong(content.group(2)));
        } catch (IllegalArgumentException ex) { // Base64가 아니거나 숫자가 long을 넘는다
            throw invalid();
        }
    }

    String encode() {
        long micros = completedAt.getEpochSecond() * MICROS_PER_SECOND + completedAt.getNano() / 1_000;
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(("v1:" + micros + ":" + donationId).getBytes(StandardCharsets.ISO_8859_1));
    }

    private static BusinessException invalid() {
        return new BusinessException(CommonErrorCode.INVALID_INPUT, "cursor가 올바르지 않습니다.");
    }
}
