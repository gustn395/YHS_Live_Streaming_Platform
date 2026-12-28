package com.yhs.livestreaming.recording.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

/** 녹화 설정의 기본값과 기동 거부 조건(RC-D028·RC-D030 (2)). RC-T008·RC-T012의 설정 몫이다. */
class RecordingPropertiesTest {

    static final String HOOK = "hook-secret-0123456789abcdefghijklm";
    static final String STREAMING = "streaming-secret-0123456789abcdefgh";
    static final String API = "api-secret-0123456789abcdefghijklmno";

    static RecordingProperties properties(String hook, Long admission, Long stop) {
        return new RecordingProperties(hook, STREAMING, API, null, null, null, null, admission, stop, null, null, null);
    }

    @Test
    void usesDecidedDefaults() {
        RecordingProperties properties = properties(HOOK, null, null);

        assertThat(properties.admissionThresholdBytes()).isEqualTo(20_000_000_000L);
        assertThat(properties.stopThresholdBytes()).isEqualTo(10_000_000_000L);
        assertThat(properties.unknownStopAfter()).isEqualTo(Duration.ofMinutes(5));
        assertThat(properties.maxDuration()).isEqualTo(Duration.ofHours(3));
        assertThat(properties.maxBytes()).isEqualTo(4_000_000_000L);
        assertThat(properties.connectTimeout()).isEqualTo(Duration.ofSeconds(1));
        assertThat(properties.readTimeout()).isEqualTo(Duration.ofSeconds(2));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   ", "short", "has space 0123456789abcdefghijklmnop", STREAMING, API})
    void refusesAMissingMalformedOrSharedHookSecret(String secret) {
        assertThatThrownBy(() -> properties(secret, null, null)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("recording.hook-secret").hasMessageNotContaining(STREAMING)
                .hasMessageNotContaining(API);
    }

    @ParameterizedTest
    @CsvSource({"10, 10", "9, 10", "10, 0", "10, -1"})
    void refusesThresholdsInTheWrongOrder(long admission, long stop) {
        assertThatThrownBy(() -> properties(HOOK, admission, stop)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void treatsABlankRootAsMissingAndRefusesARelativeOne() {
        assertThat(new RecordingProperties(HOOK, STREAMING, API, Path.of(""), null, null, null, null, null, null, null,
                null).root()).isNull();
        assertThatThrownBy(() -> new RecordingProperties(HOOK, STREAMING, API, Path.of("rec"), null, null, null, null,
                null, null, null, null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void hidesSecretsInText() {
        assertThat(properties(HOOK, null, null).toString()).doesNotContain(HOOK, STREAMING, API);
    }
}
