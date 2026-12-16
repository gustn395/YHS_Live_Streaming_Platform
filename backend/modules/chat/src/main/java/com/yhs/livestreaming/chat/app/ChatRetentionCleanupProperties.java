package com.yhs.livestreaming.chat.app;

import java.time.Duration;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.scheduling.support.CronExpression;

/**
 * 만료 삭제 설정(CH-D050~CH-D052). 비밀 값이 아니라 기본값을 둔다: 자동 실행 켜짐, 매일 04:00, 묶음 1,000건, 재시도 간격 1분·최대 3번.
 * 벗어난 값이면 {@code enabled}와 관계없이 기동에 실패한다. 재시도 값과 모든 상한은 실측이 아니라 잘못된 설정을 막는 초기 안전
 * 제한값이다.
 *
 * @param cron 실행 시각(Spring cron 6자리). 시간대는 {@link #ZONE} 고정이다. 실행될 날이 없는 식은 거부한다
 * @param maxRetries 한 묶음이 실패한 뒤 다시 시도하는 횟수(첫 시도 제외). 0이면 재시도하지 않는다
 */
@ConfigurationProperties("chat.retention.cleanup")
public record ChatRetentionCleanupProperties(Boolean enabled, String cron, Integer batchSize, Duration retryInterval,
                                             Integer maxRetries) {

    public static final ZoneId ZONE = ZoneId.of("Asia/Seoul");

    static final int MAX_BATCH_SIZE = 10_000;
    static final Duration MAX_RETRY_INTERVAL = Duration.ofHours(1);
    static final int MAX_RETRIES = 10;

    public ChatRetentionCleanupProperties {
        enabled = enabled == null || enabled;
        cron = cron == null ? "0 0 4 * * *" : cron;
        batchSize = batchSize == null ? 1_000 : batchSize;
        retryInterval = retryInterval == null ? Duration.ofMinutes(1) : retryInterval;
        maxRetries = maxRetries == null ? 3 : maxRetries;
        if (!CronExpression.isValidExpression(cron)
                || CronExpression.parse(cron).next(ZonedDateTime.now(ZONE)) == null) {
            throw new IllegalArgumentException("chat.retention.cleanup.cron은 실행 시각이 있는 Spring cron이어야 한다");
        }
        if (batchSize < 1 || batchSize > MAX_BATCH_SIZE) {
            throw new IllegalArgumentException("chat.retention.cleanup.batch-size는 1~" + MAX_BATCH_SIZE + "이어야 한다");
        }
        if (retryInterval.isZero() || retryInterval.isNegative() || retryInterval.compareTo(MAX_RETRY_INTERVAL) > 0) {
            throw new IllegalArgumentException("chat.retention.cleanup.retry-interval은 0보다 크고 1시간 이하여야 한다");
        }
        if (maxRetries < 0 || maxRetries > MAX_RETRIES) {
            throw new IllegalArgumentException("chat.retention.cleanup.max-retries는 0~" + MAX_RETRIES + "이어야 한다");
        }
    }
}
