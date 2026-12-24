package com.yhs.livestreaming.donation.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.donation.domain.InvalidDonationMessageException.Reason;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

/** DN-T004(DN-D021): 후원 메시지 규칙. 제어 문자·surrogate 거부 → strip → 보이지 않는 문자뿐이면 없음 → 300 코드 포인트. */
class DonationMessageTest {

    private static void assertRejected(String raw, Reason reason) {
        assertThatThrownBy(() -> DonationMessage.of(raw)).isInstanceOfSatisfying(InvalidDonationMessageException.class,
                e -> assertThat(e.reason()).isEqualTo(reason));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   ", "\u3000", "\u00A0", "\u2007", "\u202F", "\u200B", "\u200D", "\uFEFF", "\u2028",
            "\u2029", " \u00A0\u200B\u3000\uFEFF ", "\u2028\u200B\u2029"})
    void missingOrInvisibleOnlyMessageIsNone(String raw) {
        assertThat(DonationMessage.of(raw).value()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"\u200B", "\u00A0", " "})
    void invisibleOnlyMessageIsNoneEvenBeyondTheMaximumLength(String character) {
        assertThat(DonationMessage.of(character.repeat(301)).value()).isNull();
    }

    /** 제어 문자만 있는 입력은 "없음"이 아니라 거부다. strip()이 앞뒤 개행을 먼저 지우지 못한다. */
    @ParameterizedTest
    @ValueSource(strings = {"\n", "\t", "\r\n", " \n ", "\n안녕", "안녕\n", "안\n녕", "안\u0000녕", "안\u007F녕", "안\u0085녕"})
    void controlCharactersAreRejectedBeforeStripping(String raw) {
        assertRejected(raw, Reason.CONTROL_CHARACTER);
    }

    @ParameterizedTest
    @ValueSource(strings = {"\uD83D안녕", "안녕\uD83D", "안녕\uDE00", "\uDE00\uD83D", "\uD83D"})
    void unpairedSurrogatesAreRejected(String raw) {
        assertRejected(raw, Reason.MALFORMED_SURROGATE);
    }

    /** U+2028·U+2029는 Cc가 아니라 CH-D006과 같이 양끝에서는 지우고 가운데에서는 그대로 둔다. */
    @ParameterizedTest
    @CsvSource(quoteCharacter = '"', ignoreLeadingAndTrailingWhitespace = false, value = {
            "  안녕  ,안녕", "\u3000안녕\u3000,안녕", "\u2028안녕\u2029,안녕", "안\u2028녕,안\u2028녕", "안\u2029녕,안\u2029녕",
            "\u00A0안녕\u00A0,\u00A0안녕\u00A0", "안  녕,안  녕", "👩\u200D💻,👩\u200D💻"})
    void keepsVisibleMessagesAndStripsOnlyTheEnds(String raw, String stored) {
        assertThat(DonationMessage.of(raw).value()).isEqualTo(stored);
    }

    /** 유니코드 분류가 글자(U+3164)·기호(U+2800)라 이 기준으로는 걸러지지 않는다(DN-D021 (3)). */
    @ParameterizedTest
    @ValueSource(strings = {"\u3164", "\u2800"})
    void blankLookingLettersAndSymbolsAreKept(String raw) {
        assertThat(DonationMessage.of(raw).value()).isEqualTo(raw);
    }

    @Test
    void countsCodePointsAfterStripping() {
        assertThat(DonationMessage.of("  " + "😀".repeat(300) + "  ").value()).isEqualTo("😀".repeat(300));
        assertRejected("😀".repeat(301), Reason.TOO_LONG);
        assertRejected("가".repeat(301), Reason.TOO_LONG);
    }

    @ParameterizedTest
    @ValueSource(strings = {" 안녕", "안녕 ", "", "\u200B"})
    void constructorRejectsValuesThatWereNotNormalized(String value) {
        assertThatThrownBy(() -> new DonationMessage(value)).isInstanceOfSatisfying(
                InvalidDonationMessageException.class, e -> assertThat(e.reason()).isEqualTo(Reason.NOT_NORMALIZED));
    }

    @Test
    void exceptionDoesNotCarryTheInput() {
        assertThatThrownBy(() -> DonationMessage.of("secret\u0000")).hasMessageNotContaining("secret");
    }
}
