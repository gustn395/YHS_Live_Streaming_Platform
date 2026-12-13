package com.yhs.livestreaming.chat.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.chat.domain.InvalidMessageContentException.Reason;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * CH-T001(CH-D006): 메시지 본문 입력 규칙. 제어 문자·짝 없는 surrogate는 앞뒤 공백 제거 전에 거부하고, 제거 뒤 빈 값과 300 코드 포인트
 * 초과를 거부한다.
 */
class MessageContentTest {

    private static final String EMOJI = "😀"; // U+1F600, UTF-16 2개·코드 포인트 1개

    @Test
    void stripsLeadingAndTrailingWhitespaceIncludingUnicodeSpaces() {
        assertThat(MessageContent.of(" 　 안녕하세요  ").value()).isEqualTo("안녕하세요");
    }

    @Test
    void keepsInnerSpaces() {
        assertThat(MessageContent.of("a  b").value()).isEqualTo("a  b");
    }

    @ParameterizedTest
    @ValueSource(strings = {"\nhello", "hello\n", "hel\nlo", "hello\r", "\thello", "he\u0000llo", "he\u007Fllo",
            "he\u0085llo", "he\u009Fllo"})
    void rejectsControlCharactersBeforeStripping(String raw) {
        assertThatThrownBy(() -> MessageContent.of(raw))
                .isInstanceOfSatisfying(InvalidMessageContentException.class,
                        e -> assertThat(e.reason()).isEqualTo(Reason.CONTROL_CHARACTER));
    }

    @ParameterizedTest
    @ValueSource(strings = {"\uD83Dabc", "abc\uD83D", "abc\uDE00", "\uDE00\uD83D"})
    void rejectsUnpairedSurrogates(String raw) {
        assertThatThrownBy(() -> MessageContent.of(raw))
                .isInstanceOfSatisfying(InvalidMessageContentException.class,
                        e -> assertThat(e.reason()).isEqualTo(Reason.MALFORMED_SURROGATE));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "　 "})
    void rejectsBlank(String raw) {
        assertThatThrownBy(() -> MessageContent.of(raw))
                .isInstanceOfSatisfying(InvalidMessageContentException.class,
                        e -> assertThat(e.reason()).isEqualTo(Reason.BLANK));
    }

    @Test
    void rejectsNullAsBlank() {
        assertThatThrownBy(() -> MessageContent.of(null))
                .isInstanceOfSatisfying(InvalidMessageContentException.class,
                        e -> assertThat(e.reason()).isEqualTo(Reason.BLANK));
    }

    @Test
    void acceptsExactly300CodePoints() {
        assertThat(MessageContent.of("가".repeat(300)).value()).hasSize(300);
    }

    @Test
    void rejects301CodePoints() {
        assertThatThrownBy(() -> MessageContent.of("가".repeat(301)))
                .isInstanceOfSatisfying(InvalidMessageContentException.class,
                        e -> assertThat(e.reason()).isEqualTo(Reason.TOO_LONG));
    }

    @Test
    void countsSurrogatePairAsOneCodePoint() {
        String content = EMOJI.repeat(300);

        assertThat(content.length()).isEqualTo(600);
        assertThat(MessageContent.of(content).value()).isEqualTo(content);
        assertThatThrownBy(() -> MessageContent.of(EMOJI.repeat(301)))
                .isInstanceOfSatisfying(InvalidMessageContentException.class,
                        e -> assertThat(e.reason()).isEqualTo(Reason.TOO_LONG));
    }

    @ParameterizedTest
    @ValueSource(strings = {" a", "a\n", "", "a\u0000b", "\uD83D"})
    void constructorCannotBypassRules(String value) {
        assertThatThrownBy(() -> new MessageContent(value)).isInstanceOf(InvalidMessageContentException.class);
    }

    @Test
    void measuresLengthAfterStripping() {
        assertThat(MessageContent.of("  " + "가".repeat(300) + "  ").value()).hasSize(300);
    }
}
