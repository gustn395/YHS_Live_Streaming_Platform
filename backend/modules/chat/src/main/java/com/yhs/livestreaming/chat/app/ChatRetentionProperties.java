package com.yhs.livestreaming.chat.app;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 메시지 보관기간(CH-D013 (1)). Chat 모듈이 소유하는 설정이고 비밀 값이 아니라 기본값(30일)을 둔다. 0 이하면 모든 기록을 숨기는
 * 설정 오류이므로 기동에 실패한다. 기록 조회의 만료 판정과 만료 물리 삭제(CH-BE-10)가 같은 값을 쓴다.
 */
@ConfigurationProperties("chat.retention")
public record ChatRetentionProperties(Duration period) {

    public ChatRetentionProperties {
        period = period == null ? Duration.ofDays(30) : period;
        if (period.isZero() || period.isNegative()) {
            throw new IllegalArgumentException("chat.retention.period는 0보다 커야 한다");
        }
    }
}
