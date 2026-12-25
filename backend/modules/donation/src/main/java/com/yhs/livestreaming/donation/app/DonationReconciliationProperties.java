package com.yhs.livestreaming.donation.app;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 결제 대사 설정(DN-D031 (1)). 비밀 값이 아니라 기본값이 정책 값이다. 바꾼 값은 재시작해야 반영된다.
 *
 * @param interval   앞 실행이 끝난 뒤 다음 실행까지의 간격
 * @param stuckAfter APPROVING을 고착으로 보는 시간. 승인 호출의 최대 대기 시간보다 길어야 한다({@link DonationReconciliationService})
 * @param batchSize  작업 하나가 한 주기에 처리하는 최대 주문 수
 */
@ConfigurationProperties("donation.reconciliation")
public record DonationReconciliationProperties(Duration interval, Duration stuckAfter, Integer batchSize) {

    public DonationReconciliationProperties {
        interval = interval == null ? Duration.ofSeconds(30) : interval;
        stuckAfter = stuckAfter == null ? Duration.ofMinutes(2) : stuckAfter;
        batchSize = batchSize == null ? 50 : batchSize;
        if (interval.toMillis() <= 0) {
            throw new IllegalArgumentException("donation.reconciliation.interval은 1ms 이상이어야 한다");
        }
        if (stuckAfter.isZero() || stuckAfter.isNegative()) {
            throw new IllegalArgumentException("donation.reconciliation.stuck-after는 0보다 커야 한다");
        }
        if (batchSize <= 0) {
            throw new IllegalArgumentException("donation.reconciliation.batch-size는 0보다 커야 한다");
        }
    }
}
