package com.yhs.livestreaming.chat.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.chat.app.ChatRateLimitProperties.Window;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

/**
 * CH-T020 (9)·CH-D025 (4): 전송 제한 설정. 기본값(짧은 창 2건/1초, 긴 창 10건/10초), limit·window 0 이하 거부, 마이크로초(Redis 점수 단위)로
 * 바꾼 뒤 0·overflow·Lua 실수 정밀도(2^53) 초과 거부, 바꾼 뒤 짧은 창이 긴 창보다 작아야 함, TTL은 긴 창을 밀리초로 올림.
 */
class ChatRateLimitPropertiesTest {

    private static ChatRateLimitProperties of(int shortLimit, Duration shortWindow, int longLimit, Duration longWindow) {
        return new ChatRateLimitProperties(new Window(shortLimit, shortWindow), new Window(longLimit, longWindow));
    }

    @Test
    void defaultsToTwoPerSecondAndTenPerTenSeconds() {
        ChatRateLimitProperties defaults = new ChatRateLimitProperties(null, null);

        assertThat(defaults.shortLimit()).isEqualTo(2);
        assertThat(defaults.shortWindowMicros()).isEqualTo(1_000_000L);
        assertThat(defaults.longLimit()).isEqualTo(10);
        assertThat(defaults.longWindowMicros()).isEqualTo(10_000_000L);
        assertThat(defaults.ttlMillis()).isEqualTo(10_000L);
    }

    @Test
    void missingFieldsOfAWindowFallBackToThatWindowsDefaults() {
        ChatRateLimitProperties partial = new ChatRateLimitProperties(new Window(5, null), new Window(null,
                Duration.ofSeconds(30)));

        assertThat(partial.shortLimit()).isEqualTo(5);
        assertThat(partial.shortWindowMicros()).isEqualTo(1_000_000L);
        assertThat(partial.longLimit()).isEqualTo(10);
        assertThat(partial.longWindowMicros()).isEqualTo(30_000_000L);
    }

    @Test
    void customValuesAreKept() {
        ChatRateLimitProperties custom = of(3, Duration.ofMillis(500), 7, Duration.ofSeconds(4));

        assertThat(custom.shortLimit()).isEqualTo(3);
        assertThat(custom.shortWindowMicros()).isEqualTo(500_000L);
        assertThat(custom.longLimit()).isEqualTo(7);
        assertThat(custom.longWindowMicros()).isEqualTo(4_000_000L);
    }

    /** 운영에서 바꾸는 방법(환경변수)으로 실제 바인딩된다. {@code short}·{@code long}은 Java 예약어라 이름을 따로 지정했다. */
    @Test
    void bindsFromEnvironmentVariables() {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new SystemEnvironmentPropertySource("test-systemEnvironment", Map.of(
                "CHAT_RATELIMIT_SHORT_LIMIT", "3", "CHAT_RATELIMIT_SHORT_WINDOW", "2s",
                "CHAT_RATELIMIT_LONG_LIMIT", "4", "CHAT_RATELIMIT_LONG_WINDOW", "20s")));

        ChatRateLimitProperties bound = Binder.get(environment)
                .bind("chat.rate-limit", ChatRateLimitProperties.class).get();

        assertThat(bound.shortLimit()).isEqualTo(3);
        assertThat(bound.shortWindowMicros()).isEqualTo(2_000_000L);
        assertThat(bound.longLimit()).isEqualTo(4);
        assertThat(bound.longWindowMicros()).isEqualTo(20_000_000L);
    }

    @ParameterizedTest
    @ValueSource(strings = {"chat.rate-limit.short.limit=0", "chat.rate-limit.long.window=0s",
            "chat.rate-limit.short.window=10s", "chat.rate-limit.short.window=999ns"})
    void invalidSettingStopsApplicationStartup(String property) {
        new ApplicationContextRunner().withUserConfiguration(PropertiesConfig.class).withPropertyValues(property)
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void defaultsStartWithoutAnySetting() {
        new ApplicationContextRunner().withUserConfiguration(PropertiesConfig.class)
                .run(context -> assertThat(context.getBean(ChatRateLimitProperties.class).shortLimit()).isEqualTo(2));
    }

    @EnableConfigurationProperties(ChatRateLimitProperties.class)
    static class PropertiesConfig {
    }

    @Test
    void ttlRoundsLongWindowUpToWholeMilliseconds() {
        ChatRateLimitProperties sub = of(1, Duration.ofNanos(1_000), 2, Duration.ofNanos(1_500_000));

        assertThat(sub.longWindowMicros()).isEqualTo(1_500L);
        assertThat(sub.ttlMillis()).isEqualTo(2L);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void rejectsNonPositiveLimit(int limit) {
        assertThatThrownBy(() -> of(limit, Duration.ofSeconds(1), 10, Duration.ofSeconds(10)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("chat.rate-limit.short.limit");
        assertThatThrownBy(() -> of(2, Duration.ofSeconds(1), limit, Duration.ofSeconds(10)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("chat.rate-limit.long.limit");
    }

    @ParameterizedTest
    @ValueSource(longs = {0L, -1L})
    void rejectsNonPositiveWindow(long millis) {
        assertThatThrownBy(() -> of(2, Duration.ofMillis(millis), 10, Duration.ofSeconds(10)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("chat.rate-limit.short.window");
        assertThatThrownBy(() -> of(2, Duration.ofSeconds(1), 10, Duration.ofMillis(millis)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("chat.rate-limit.long.window");
    }

    @Test
    void rejectsWindowThatBecomesZeroInMicroseconds() {
        assertThatThrownBy(() -> of(2, Duration.ofNanos(999), 10, Duration.ofSeconds(10)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("chat.rate-limit.short.window");
    }

    @Test
    void rejectsMicrosecondOverflow() {
        assertThatThrownBy(() -> of(2, Duration.ofSeconds(1), 10, Duration.ofSeconds(Long.MAX_VALUE)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("chat.rate-limit.long.window");
    }

    @Test
    void acceptsLuaDoublePrecisionMaximumAndRejectsAbove() {
        long max = ChatRateLimitProperties.MAX_WINDOW_MICROS; // 2^53: Lua·ZSET 점수(double)가 정수를 정확히 나타내는 범위

        assertThat(of(2, Duration.ofSeconds(1), 10, Duration.ofNanos(max * 1_000)).longWindowMicros()).isEqualTo(max);
        assertThatThrownBy(() -> of(2, Duration.ofSeconds(1), 10, Duration.ofNanos((max + 1) * 1_000)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("chat.rate-limit.long.window");
    }

    @Test
    void shortWindowMustBeShorterThanLongWindowAfterConversion() {
        assertThatThrownBy(() -> of(2, Duration.ofSeconds(10), 10, Duration.ofSeconds(10)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("chat.rate-limit.short.window");
        assertThatThrownBy(() -> of(2, Duration.ofSeconds(11), 10, Duration.ofSeconds(10)))
                .isInstanceOf(IllegalArgumentException.class);
        // 나노초로는 짧지만 마이크로초로 자르면 같아지는 값도 거부한다
        assertThatThrownBy(() -> of(2, Duration.ofNanos(1_000_100), 10, Duration.ofNanos(1_000_900)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("chat.rate-limit.short.window");
    }
}
