package com.yhs.livestreaming.chat.app;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 채팅 접속 기록의 만료 시간과 갱신 주기(CH-D045 (2)). 기본값은 60초·20초다. 1ms 미만이거나 갱신 주기가 만료 시간 이상이면 기동에
 * 실패한다(Redis에 쓰는 단위인 ms로 비교한다). 만료 시간은 36500일을 넘을 수 없다(Redis 점수의 정수 정밀도). 바꾸면 재시작해야 반영된다.
 */
@ConfigurationProperties("chat.presence")
public record ChatPresenceProperties(Duration ttl, Duration refreshInterval) {

    /** Redis 점수(double)가 만료 시각(ms)을 정확히 나타내는 범위를 넘지 않게 하는 상한. */
    private static final Duration MAX_TTL = Duration.ofDays(36_500);

    public ChatPresenceProperties {
        ttl = ttl == null ? Duration.ofSeconds(60) : ttl;
        refreshInterval = refreshInterval == null ? Duration.ofSeconds(20) : refreshInterval;
        if (ttl.compareTo(MAX_TTL) > 0 || refreshInterval.compareTo(ttl) >= 0 || refreshInterval.isNegative()
                || refreshInterval.toMillis() < 1 || refreshInterval.toMillis() >= ttl.toMillis()) {
            throw new IllegalArgumentException("chat.presence는 1ms <= refresh-interval < ttl <= 36500일이어야 한다: ttl=" + ttl
                    + ", refresh-interval=" + refreshInterval);
        }
    }
}
