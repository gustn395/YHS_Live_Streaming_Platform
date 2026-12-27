package com.yhs.livestreaming.chat.in;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** {@code from}의 형식(CH-D081 (1)(3), CH-T060). */
class UtcInstantEditorTest {

    @ParameterizedTest
    @CsvSource({
            "2026-12-27T08:10:00Z, 2026-12-27T08:10:00Z",
            "2026-12-27T08:10:00.1Z, 2026-12-27T08:10:00.100Z",
            "2026-12-27T08:10:00.123456Z, 2026-12-27T08:10:00.123456Z",
            "2026-12-27T08:10:00.123456789Z, 2026-12-27T08:10:00.123456789Z",
            "2028-02-29T23:59:59.999999999Z, 2028-02-29T23:59:59.999999999Z",
            "0000-01-01T00:00:00Z, 0000-01-01T00:00:00Z",
            "9999-12-31T23:59:59Z, 9999-12-31T23:59:59Z"})
    void acceptsUtcInstantWithUpToNineFractionDigits(String text, Instant expected) {
        UtcInstantEditor editor = new UtcInstantEditor();

        editor.setAsText(text);

        assertThat(editor.getValue()).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "", " ", "abc",
            "1798359000000", "0", // epoch
            "2026-12-27", "2026-12-27T08:10Z", "2026-12-27 08:10:00Z",
            "2026-12-27T08:10:00", // 시간대 없음
            "2026-12-27T08:10:00+09:00", "2026-12-27T08:10:00+00:00", "2026-12-27T08:10:00 09:00",
            "2026-12-27t08:10:00Z", "2026-12-27T08:10:00z", " 2026-12-27T08:10:00Z", "2026-12-27T08:10:00Z ",
            "2026-12-27T08:10:00.Z", "2026-12-27T08:10:00.1234567890Z", "2026-12-27T08:10:00,5Z",
            "Sun, 27 Dec 2026 08:10:00 GMT", // RFC 1123
            "2026-02-29T00:00:00Z", "2026-02-30T00:00:00Z", "2026-13-01T00:00:00Z", "2026-00-10T00:00:00Z",
            "2026-12-27T24:00:00Z", "2026-12-27T25:00:00Z", "2026-12-27T08:60:00Z",
            "2026-12-27T23:59:60Z", "2026-12-27T08:10:60Z", // 윤초 포함
            "+10000-01-01T00:00:00Z", "10000-01-01T00:00:00Z", "-0001-01-01T00:00:00Z"})
    void rejectsEverythingElse(String text) {
        assertThatThrownBy(() -> new UtcInstantEditor().setAsText(text)).isInstanceOf(IllegalArgumentException.class);
    }
}
