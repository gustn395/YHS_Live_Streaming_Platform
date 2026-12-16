package com.yhs.livestreaming.comment.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.comment.domain.InvalidCommentContentException.Reason;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * CM-T001·CM-T006(CM-D008): 댓글 본문 입력 규칙. 문자 검사(정규화 전 원본 전체) → 개행 통일 → 앞뒤 공백 제거 → 빈 본문 → 길이 순서다.
 */
class CommentContentTest {

    private static final String GRINNING = "😀"; // U+1F600, UTF-16 2개·코드 포인트 1개
    /** 가족 이모지: 이모지 3개를 ZWJ(U+200D, Cf) 2개로 이은 것. 코드 포인트 5개. */
    private static final String FAMILY = "👨\u200D👩\u200D👧";

    private static void assertRejected(String raw, Reason reason) {
        assertThatThrownBy(() -> CommentContent.of(raw))
                .isInstanceOfSatisfying(InvalidCommentContentException.class,
                        e -> assertThat(e.reason()).isEqualTo(reason));
    }

    @Test
    void stripsLeadingAndTrailingWhitespace() {
        assertThat(CommentContent.of(" \n\t\u3000안녕하세요\u2003\r\n ").value()).isEqualTo("안녕하세요");
    }

    @Test
    void keepsInnerNewlinesTabsAndSpaces() {
        assertThat(CommentContent.of("첫 줄\n\n\t둘째  줄").value()).isEqualTo("첫 줄\n\n\t둘째  줄");
    }

    @Test
    void unifiesLineBreaksToLineFeed() {
        assertThat(CommentContent.of("a\r\nb\rc\nd\r\r\ne").value()).isEqualTo("a\nb\nc\nd\n\ne");
    }

    @ParameterizedTest
    @ValueSource(strings = {"he\u0000llo", "he\u0008llo", "he\u000Bllo", "he\u001Bllo", "he\u007Fllo", "he\u0085llo",
            "he\u009Fllo"})
    void rejectsControlCharactersOtherThanLineBreaksAndTab(String raw) {
        assertRejected(raw, Reason.CONTROL_CHARACTER);
    }

    @ParameterizedTest
    @ValueSource(strings = {"\u001Chello", "hello\u001F", "\u000Bhello", "hello\u000C"})
    void rejectsControlCharactersThatStrippingWouldRemove(String raw) {
        assertRejected(raw, Reason.CONTROL_CHARACTER);
    }

    // surrogate가 홀로 든 문자열은 @ValueSource로 쓰면 JUnit XML 결과 기록을 깨뜨릴 수 있어 코드 값으로 넘긴다
    @ParameterizedTest
    @CsvSource({"D83D,0061", "0061,D83D", "0061,DE00", "DE00,D83D", "D83D,D83D"})
    void rejectsUnpairedSurrogates(String first, String second) {
        String raw = "" + (char) Integer.parseInt(first, 16) + (char) Integer.parseInt(second, 16);
        assertRejected(raw, Reason.MALFORMED_SURROGATE);
    }

    @Test
    void rejectsMissingValueAsBlank() {
        assertRejected(null, Reason.BLANK);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "", "   ", "\r\n\t\n",
            "\u00A0", "\u2007\u202F", // strip()이 지우지 않는 공백류
            "\u200B", "\u200D\uFEFF", "\u202E", // 서식 문자(Cf)만
            " \u00A0\n\u200B\u3000", "\u2028\u2029"
    })
    void rejectsContentWithoutVisibleCharacters(String raw) {
        assertRejected(raw, Reason.BLANK);
    }

    @Test
    void rejectsSupplementaryFormatCharactersOnlyAsBlank() { // U+E0001(Cf, 보조 평면)
        assertRejected(new String(Character.toChars(0xE0001)), Reason.BLANK);
    }

    @Test
    void acceptsEmojiJoinedByFormatCharacters() {
        assertThat(CommentContent.of(FAMILY).value()).isEqualTo(FAMILY);
    }

    @Test
    void keepsFormatAndNoBreakSpaceCharactersAroundText() { // strip()이 지우지 않는 문자는 그대로 남는다
        assertThat(CommentContent.of("\u00A0\u202E본문\uFEFF").value()).isEqualTo("\u00A0\u202E본문\uFEFF");
    }

    @Test
    void acceptsExactly1000CodePointsAndRejects1001() {
        assertThat(CommentContent.of("가".repeat(1000)).value()).hasSize(1000);
        assertRejected("가".repeat(1001), Reason.TOO_LONG);
    }

    @Test
    void countsSupplementaryCharacterAsOne() {
        assertThat(CommentContent.of(GRINNING.repeat(1000)).value()).hasSize(2000);
        assertRejected(GRINNING.repeat(1001), Reason.TOO_LONG);
    }

    @Test
    void measuresLengthAfterNormalization() {
        assertThat(CommentContent.of("  " + "가".repeat(1000) + "\r\n").value()).hasSize(1000);
        assertThat(CommentContent.of("a\r\n".repeat(499) + "ab").value()).hasSize(1000);
    }

    @Test
    void countsNoBreakSpacesThatRemainAfterStripping() { // FE 계산과 맞춰야 하는 차이(CM-D008 (6))
        assertRejected("\u00A0" + "가".repeat(1000), Reason.TOO_LONG);
    }

    @ParameterizedTest
    @ValueSource(strings = {" a", "a\n", "a\r\nb", "a\rb"})
    void constructorRejectsValuesThatAreNotNormalized(String value) {
        assertThatThrownBy(() -> new CommentContent(value))
                .isInstanceOfSatisfying(InvalidCommentContentException.class,
                        e -> assertThat(e.reason()).isEqualTo(Reason.NOT_NORMALIZED));
    }

    @Test
    void exceptionMessageDoesNotContainTheInput() {
        assertThatThrownBy(() -> CommentContent.of("비밀\u0000본문")).hasMessageNotContaining("비밀");
    }
}
