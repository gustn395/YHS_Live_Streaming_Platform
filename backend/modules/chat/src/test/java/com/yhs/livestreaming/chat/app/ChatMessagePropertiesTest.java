package com.yhs.livestreaming.chat.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * CH-T049(설정 몫, CH-D021 (1)): 저장 잠금 대기 한도. 기본 2초, 0 이하 거부, 밀리초 올림(1ms 미만 양수가 0 = 제한 없음이 되지 않음),
 * 밀리초 변환 overflow와 PostgreSQL {@code lock_timeout} 허용 범위(정수 밀리초, 최대 2147483647) 초과 거부.
 */
class ChatMessagePropertiesTest {

    @Test
    void defaultsToTwoSeconds() {
        assertThat(new ChatMessageProperties(null).lockTimeoutMillis()).isEqualTo(2000L);
    }

    @Test
    void keepsWholeMilliseconds() {
        assertThat(new ChatMessageProperties(Duration.ofMillis(250)).lockTimeoutMillis()).isEqualTo(250L);
    }

    @Test
    void roundsSubMillisecondUpSoPositiveNeverBecomesUnlimited() {
        assertThat(new ChatMessageProperties(Duration.ofNanos(1)).lockTimeoutMillis()).isEqualTo(1L);
        assertThat(new ChatMessageProperties(Duration.ofNanos(1_500_000)).lockTimeoutMillis()).isEqualTo(2L);
    }

    @ParameterizedTest
    @ValueSource(longs = {0L, -1L})
    void rejectsZeroOrNegative(long millis) {
        assertThatThrownBy(() -> new ChatMessageProperties(Duration.ofMillis(millis)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("chat.message.lock-timeout");
    }

    @Test
    void acceptsPostgresMaximum() {
        assertThat(new ChatMessageProperties(Duration.ofMillis(Integer.MAX_VALUE)).lockTimeoutMillis())
                .isEqualTo(Integer.MAX_VALUE);
    }

    @Test
    void rejectsAbovePostgresMaximumIncludingRoundUp() {
        assertThatThrownBy(() -> new ChatMessageProperties(Duration.ofMillis(Integer.MAX_VALUE + 1L)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ChatMessageProperties(Duration.ofMillis(Integer.MAX_VALUE).plusNanos(1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsMillisecondOverflow() {
        assertThatThrownBy(() -> new ChatMessageProperties(Duration.ofSeconds(Long.MAX_VALUE)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
