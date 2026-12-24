package com.yhs.livestreaming.donation.app;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 후원 주문 설정. 비밀 값이 아니라 기본값이 정책 값이다. 바꾼 값은 재시작해야 반영된다. 0 이하면 기동에 실패한다.
 *
 * @param ttl       주문 유효 시간(DN-D020). 새 주문에만 적용된다
 * @param rateLimit 회원당 주문 생성 요청 제한(DN-D022)
 */
@ConfigurationProperties("donation.order")
public record DonationOrderProperties(Duration ttl, RateLimit rateLimit) {

    /** 고정 창 하나. 창 길이는 Redis 만료 단위인 밀리초로 잘라 쓴다. */
    public record RateLimit(Integer limit, Duration window) {

        public RateLimit {
            limit = limit == null ? 10 : limit;
            window = window == null ? Duration.ofMinutes(10) : window;
            if (limit <= 0) {
                throw new IllegalArgumentException("donation.order.rate-limit.limit는 0보다 커야 한다");
            }
            if (window.toMillis() <= 0) {
                throw new IllegalArgumentException("donation.order.rate-limit.window는 1ms 이상이어야 한다");
            }
        }
    }

    public DonationOrderProperties {
        ttl = ttl == null ? Duration.ofMinutes(30) : ttl;
        rateLimit = rateLimit == null ? new RateLimit(null, null) : rateLimit;
        if (ttl.isZero() || ttl.isNegative()) {
            throw new IllegalArgumentException("donation.order.ttl은 0보다 커야 한다");
        }
    }
}
