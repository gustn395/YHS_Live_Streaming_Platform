package com.yhs.livestreaming.donation.app;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Outbox 전달 설정(DN-D044, DN-D045). 비밀 값이 아니라 기본값이 정책 값이다. 바꾼 값은 재시작해야 반영된다.
 *
 * @param interval       앞 실행이 끝난 뒤 다음 실행까지의 간격
 * @param batchSize      한 주기에 전달하는 최대 건수(신규와 재시도의 합)
 * @param initialBackoff 첫 재시도까지의 간격
 * @param maxBackoff     재시도 간격의 상한
 * @param maxCycleTime   주기를 시작한 뒤 새 전달을 시작할 수 있는 시간
 */
@ConfigurationProperties("donation.outbox")
public record DonationOutboxProperties(Duration interval, Integer batchSize, Duration initialBackoff,
                                       Duration maxBackoff, Duration maxCycleTime) {

    public DonationOutboxProperties {
        interval = interval == null ? Duration.ofSeconds(2) : interval;
        batchSize = batchSize == null ? 50 : batchSize;
        initialBackoff = initialBackoff == null ? Duration.ofSeconds(5) : initialBackoff;
        maxBackoff = maxBackoff == null ? Duration.ofMinutes(10) : maxBackoff;
        maxCycleTime = maxCycleTime == null ? Duration.ofSeconds(10) : maxCycleTime;
        if (interval.toMillis() <= 0) {
            throw new IllegalArgumentException("donation.outbox.interval은 1ms 이상이어야 한다");
        }
        if (batchSize <= 0) {
            throw new IllegalArgumentException("donation.outbox.batch-size는 0보다 커야 한다");
        }
        if (initialBackoff.toMillis() <= 0) {
            throw new IllegalArgumentException("donation.outbox.initial-backoff는 1ms 이상이어야 한다");
        }
        if (maxBackoff.compareTo(initialBackoff) < 0) {
            throw new IllegalArgumentException("donation.outbox.max-backoff는 initial-backoff보다 짧을 수 없다");
        }
        if (maxCycleTime.isZero() || maxCycleTime.isNegative()) {
            throw new IllegalArgumentException("donation.outbox.max-cycle-time은 0보다 커야 한다");
        }
    }
}
