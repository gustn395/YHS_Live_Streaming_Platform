package com.yhs.livestreaming.donation.app;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Webhook 조회 예약 설정(DN-D055 (4)). 비밀 값이 아니라 기본값이 정책 값이다. 바꾼 값은 재시작해야 반영된다.
 *
 * @param lookupInterval Webhook 때문에 더하는 조회의 주문별 최소 간격. 재시도 간격이기도 해서 재시도 기한보다 짧아야 한다
 */
@ConfigurationProperties("donation.webhook")
public record DonationWebhookProperties(Duration lookupInterval) {

    /** 첫 수신부터 이 시간이 지나면 실패한 조회를 다시 시도하지 않는다(DN-D057 (4)). */
    static final Duration RETRY_PERIOD = Duration.ofHours(24);

    public DonationWebhookProperties {
        lookupInterval = lookupInterval == null ? Duration.ofMinutes(10) : lookupInterval;
        if (lookupInterval.toMillis() <= 0 || lookupInterval.compareTo(RETRY_PERIOD) >= 0) {
            throw new IllegalArgumentException("donation.webhook.lookup-interval은 1ms 이상이고 24시간보다 짧아야 한다");
        }
    }
}
