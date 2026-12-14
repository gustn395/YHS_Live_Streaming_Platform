package com.yhs.livestreaming.chat.app;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 메시지 저장 잠금 대기 한도(CH-D021 (1)). 비밀 값이 아니라 기본값(2초)을 둔다. PostgreSQL {@code lock_timeout}은 정수 밀리초이고 0은 제한
 * 없음이라, 1ms 미만 양수는 올려서 1ms로 만들고(0으로 내려가 제한이 풀리지 않게) 0 이하·밀리초 overflow·PostgreSQL 허용 최대
 * ({@value #POSTGRES_MAX_MILLIS}ms) 초과는 기동 시 거부한다.
 */
@ConfigurationProperties("chat.message")
public record ChatMessageProperties(Duration lockTimeout) {

    static final long POSTGRES_MAX_MILLIS = Integer.MAX_VALUE;

    public ChatMessageProperties {
        lockTimeout = lockTimeout == null ? Duration.ofSeconds(2) : lockTimeout;
        if (lockTimeout.isZero() || lockTimeout.isNegative()) {
            throw new IllegalArgumentException("chat.message.lock-timeout은 0보다 커야 한다");
        }
        if (roundUpMillis(lockTimeout) > POSTGRES_MAX_MILLIS) {
            throw new IllegalArgumentException("chat.message.lock-timeout은 " + POSTGRES_MAX_MILLIS + "ms 이하여야 한다");
        }
    }

    /** 밀리초로 올린 한도. 1 이상 {@value #POSTGRES_MAX_MILLIS} 이하다. */
    public long lockTimeoutMillis() {
        return roundUpMillis(lockTimeout);
    }

    /** 밀리초 올림. 밀리초로 나타낼 수 없을 만큼 크면 {@link Long#MAX_VALUE}(범위 검사에서 거부된다). */
    private static long roundUpMillis(Duration duration) {
        try {
            long millis = duration.toMillis();
            return duration.minusMillis(millis).isZero() ? millis : Math.addExact(millis, 1L);
        } catch (ArithmeticException overflow) {
            return Long.MAX_VALUE;
        }
    }
}
