package com.yhs.livestreaming.chat.app;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.Name;

/**
 * 회원 단위 전송 제한 설정(CH-D025 (4)). 비밀 값이 아니라 기본값(짧은 창 2건/1초, 긴 창 10건/10초)을 둔다. 바꾼 값은 재시작해야 반영된다.
 *
 * <p>창 길이는 Redis 점수 단위인 마이크로초로 잘라 쓴다. 다음은 기동 시 거부한다: limit·window가 0 이하, 마이크로초로 바꾸면 0이 되거나
 * overflow, Lua·ZSET 점수(double)가 정수를 정확히 나타내는 범위({@value #MAX_WINDOW_MICROS}µs = 2^53) 초과, 바꾼 뒤 짧은 창이 긴 창보다
 * 작지 않음. 키 TTL은 긴 창을 밀리초로 올린 값이다(마지막 허용 뒤 긴 창이 지나기 전에 키가 사라지지 않게).
 */
@ConfigurationProperties("chat.rate-limit")
public record ChatRateLimitProperties(@Name("short") Window shortTerm, @Name("long") Window longTerm) {

    /** Lua 숫자·Redis ZSET 점수(IEEE 754 double)가 모든 정수를 정확히 나타내는 최대값(2^53). */
    public static final long MAX_WINDOW_MICROS = 1L << 53;

    private static final Window SHORT_DEFAULT = new Window(2, Duration.ofSeconds(1));
    private static final Window LONG_DEFAULT = new Window(10, Duration.ofSeconds(10));

    /** 창 하나. 비어 있는 값은 그 창의 기본값을 쓴다. */
    public record Window(Integer limit, Duration window) {
    }

    public ChatRateLimitProperties {
        shortTerm = withDefaults(shortTerm, SHORT_DEFAULT);
        longTerm = withDefaults(longTerm, LONG_DEFAULT);
        requirePositive(shortTerm.limit(), "chat.rate-limit.short.limit");
        requirePositive(longTerm.limit(), "chat.rate-limit.long.limit");
        long shortMicros = micros(shortTerm.window(), "chat.rate-limit.short.window");
        long longMicros = micros(longTerm.window(), "chat.rate-limit.long.window");
        if (shortMicros >= longMicros) {
            throw new IllegalArgumentException(
                    "chat.rate-limit.short.window는 마이크로초로 바꾼 뒤에도 chat.rate-limit.long.window보다 짧아야 한다");
        }
    }

    public int shortLimit() {
        return shortTerm.limit();
    }

    public long shortWindowMicros() {
        return micros(shortTerm.window(), "chat.rate-limit.short.window");
    }

    public int longLimit() {
        return longTerm.limit();
    }

    public long longWindowMicros() {
        return micros(longTerm.window(), "chat.rate-limit.long.window");
    }

    /** 키 TTL: 긴 창을 밀리초로 올린 값. */
    public long ttlMillis() {
        long micros = longWindowMicros();
        return micros / 1_000 + (micros % 1_000 == 0 ? 0 : 1);
    }

    private static Window withDefaults(Window window, Window defaults) {
        if (window == null) {
            return defaults;
        }
        return new Window(window.limit() == null ? defaults.limit() : window.limit(),
                window.window() == null ? defaults.window() : window.window());
    }

    private static void requirePositive(int limit, String name) {
        if (limit <= 0) {
            throw new IllegalArgumentException(name + "는 0보다 커야 한다");
        }
    }

    /** 마이크로초로 자른 창 길이. 1 이상 {@value #MAX_WINDOW_MICROS} 이하가 아니면 거부한다. */
    private static long micros(Duration window, String name) {
        if (window.isZero() || window.isNegative()) {
            throw new IllegalArgumentException(name + "는 0보다 커야 한다");
        }
        long micros;
        try {
            micros = Math.addExact(Math.multiplyExact(window.getSeconds(), 1_000_000L), window.getNano() / 1_000);
        } catch (ArithmeticException overflow) {
            throw new IllegalArgumentException(name + "가 너무 크다(마이크로초 overflow)");
        }
        if (micros == 0) {
            throw new IllegalArgumentException(name + "는 마이크로초로 바꾼 뒤에도 0보다 커야 한다");
        }
        if (micros > MAX_WINDOW_MICROS) {
            throw new IllegalArgumentException(name + "는 " + MAX_WINDOW_MICROS + "µs 이하여야 한다(Redis 점수 정밀도)");
        }
        return micros;
    }
}
