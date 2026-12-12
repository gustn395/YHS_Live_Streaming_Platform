package com.yhs.livestreaming.streaming.app;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 시청자 수 캐시 설정(ST-D046). 비밀 값이 아니라 기본값을 둔다: 성공 결과 5초, 집계 불가 1초, 방송별 항목 상한 1,024개. 0 이하면 기동에
 * 실패한다.
 */
@ConfigurationProperties("streaming.viewers")
public record ViewerCountProperties(Duration cacheTtl, Duration failureTtl, Integer maxEntries) {

    public ViewerCountProperties {
        cacheTtl = cacheTtl == null ? Duration.ofSeconds(5) : cacheTtl;
        failureTtl = failureTtl == null ? Duration.ofSeconds(1) : failureTtl;
        maxEntries = maxEntries == null ? 1024 : maxEntries;
        if (cacheTtl.isZero() || cacheTtl.isNegative()) {
            throw new IllegalArgumentException("streaming.viewers.cache-ttl은 0보다 커야 한다");
        }
        if (failureTtl.isZero() || failureTtl.isNegative()) {
            throw new IllegalArgumentException("streaming.viewers.failure-ttl은 0보다 커야 한다");
        }
        if (maxEntries <= 0) {
            throw new IllegalArgumentException("streaming.viewers.max-entries는 0보다 커야 한다");
        }
    }
}
