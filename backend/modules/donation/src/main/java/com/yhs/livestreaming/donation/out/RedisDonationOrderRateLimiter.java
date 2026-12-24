package com.yhs.livestreaming.donation.out;

import com.yhs.livestreaming.donation.app.DonationOrderProperties;
import com.yhs.livestreaming.donation.app.DonationOrderProperties.RateLimit;
import com.yhs.livestreaming.donation.app.DonationOrderRateLimiter;
import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import com.yhs.livestreaming.global.error.TooManyRequestsException;
import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/**
 * Redis 고정 창 주문 생성 요청 제한(DN-D022). 증가와 최초 만료 설정은 {@code redis/donation/order_rate_limit.lua} 한 번으로 원자적이다.
 *
 * <p>Redis 오류와 null·예상 밖 결과는 503이다(fail-closed). 다시 부르지 않는다.
 */
@Component
@EnableConfigurationProperties(DonationOrderProperties.class)
public class RedisDonationOrderRateLimiter implements DonationOrderRateLimiter {

    static final String KEY_PREFIX = "donation:order-rate:";

    private static final Logger log = LoggerFactory.getLogger(RedisDonationOrderRateLimiter.class);

    @SuppressWarnings("rawtypes")
    private static final DefaultRedisScript<List> SCRIPT = new DefaultRedisScript<>();

    static {
        SCRIPT.setLocation(new ClassPathResource("redis/donation/order_rate_limit.lua"));
        SCRIPT.setResultType(List.class);
    }

    private final StringRedisTemplate redis;
    private final RateLimit limits;

    public RedisDonationOrderRateLimiter(StringRedisTemplate redis, DonationOrderProperties properties) {
        this.redis = redis;
        this.limits = properties.rateLimit();
    }

    @Override
    public void acquire(long memberId) {
        Object result;
        try {
            result = redis.execute(SCRIPT, List.of(KEY_PREFIX + memberId), Integer.toString(limits.limit()),
                    Long.toString(limits.window().toMillis()));
        } catch (RuntimeException failure) { // Spring이 DataAccessException으로 바꾸지 않는 클라이언트 오류도 판정 불가다
            throw unavailable(memberId, failure.getClass().getName());
        }
        if (!(result instanceof List<?> values) || values.size() != 2 || !(values.get(0) instanceof Long allowed)
                || !(values.get(1) instanceof Long remaining) || (allowed != 0L && allowed != 1L)) {
            throw unavailable(memberId, "unexpected-result");
        }
        if (allowed == 0L) {
            throw new TooManyRequestsException(CommonErrorCode.TOO_MANY_REQUESTS,
                    "후원 요청이 너무 많습니다. 잠시 후 다시 시도해 주세요.", Duration.ofMillis(remaining));
        }
    }

    private static BusinessException unavailable(long memberId, String failure) {
        log.warn("donation order rate limit unavailable: memberId={}, failure={}", memberId, failure);
        return new BusinessException(CommonErrorCode.RATE_LIMIT_UNAVAILABLE,
                "지금은 후원 요청을 처리할 수 없습니다. 잠시 후 다시 시도해 주세요.");
    }
}
