package com.yhs.livestreaming.donation.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** DN-T022(커서 거부): 목록 커서의 형식과 검증(DN-D049). */
class DonationCursorTest {

    private static String encoded(String content) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(content.getBytes(StandardCharsets.UTF_8));
    }

    private static void assertRejected(String cursor) {
        assertThatThrownBy(() -> DonationCursor.parse(cursor)).isInstanceOfSatisfying(BusinessException.class,
                ex -> assertThat(ex.errorCode()).isEqualTo(CommonErrorCode.INVALID_INPUT));
    }

    @Test
    void encodesTheEpochMicrosecondsAndTheDonationId() {
        String cursor = new DonationCursor(Instant.parse("1970-01-01T00:00:01.234567Z"), 89).encode();

        assertThat(cursor).isEqualTo(encoded("v1:1234567:89"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"v1:0:1", "v1:1798185600123456:42", "v1:9223372036854775807:9223372036854775807"})
    void readsBackExactlyWhatItWrote(String content) {
        String cursor = encoded(content);

        assertThat(DonationCursor.parse(cursor).encode()).isEqualTo(cursor);
        assertThat(cursor.length()).isLessThanOrEqualTo(DonationCursor.MAX_LENGTH);
    }

    @Test
    void keepsMicrosecondsApartWithinTheSameMillisecond() {
        Instant time = Instant.parse("2026-12-25T08:00:00.123456Z");

        assertThat(DonationCursor.parse(new DonationCursor(time, 7).encode())).isEqualTo(new DonationCursor(time, 7));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "v2:1:1", "V1:1:1", "1:1", // 버전
            "v1", "v1:1", "v1:1:1:1", "v1::1", "v1:1:", // 필드 개수
            "v1:a:1", "v1:1:a", "v1:1.5:1", "v1: 1:1", "v1:1:1\n", "v1:１:1", // 숫자 형식(전각 숫자 포함)
            "v1:+1:1", "v1:007:1", "v1:1:01", // 서버가 만들지 않는 표기
            "v1:-1:1", "v1:1:0", "v1:1:-1", // 범위
            "v1:9223372036854775808:1", "v1:1:9223372036854775808"}) // long 초과
    void rejectsContentTheServerNeverWrites(String content) {
        assertRejected(encoded(content));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "!!!!", "한글", "djE6MToxMA==", "djE6MToxMB", "djE6+/", "A"})
    void rejectsTextThatIsNotAnUnpaddedBase64UrlCursor(String cursor) {
        assertRejected(cursor);
    }

    /** 위의 {@code djE6MToxMA==}(패딩)와 {@code djE6MToxMB}(버려지는 비트가 다름)는 이 커서와 같은 바이트로 풀린다. */
    @Test
    void acceptsTheCanonicalFormOfTheRejectedVariants() {
        assertThat(DonationCursor.parse("djE6MToxMA")).isEqualTo(new DonationCursor(Instant.EPOCH.plusNanos(1_000), 10));
    }

    /** 결과만 본다. 정상 커서는 상한보다 짧아, 거부한 것이 길이 검사인지 뒤의 형식 검사인지는 결과로 구분할 수 없다. */
    @Test
    void rejectsTextLongerThanTheLimit() {
        assertRejected("A".repeat(DonationCursor.MAX_LENGTH + 1));
        assertRejected("A".repeat(1_000_000));
    }
}
