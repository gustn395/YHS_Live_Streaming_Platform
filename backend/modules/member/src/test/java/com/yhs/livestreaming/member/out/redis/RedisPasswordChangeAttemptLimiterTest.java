package com.yhs.livestreaming.member.out.redis;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.member.app.limit.LoginAttemptLimiter.FailureOutcome;
import com.yhs.livestreaming.member.app.limit.MemberLimitProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.data.redis.test.autoconfigure.DataRedisTest;

/**
 * MB-T074(저장소): 비밀번호 변경 실패 제한(MB-D033). 회원 ID 기준 별도 카운터, 10회 실패 시 15분 차단, 성공 시 초기화,
 * 로그인 실패 카운터와 분리.
 */
@DataRedisTest
class RedisPasswordChangeAttemptLimiterTest extends RedisTestSupport {

    private RedisPasswordChangeAttemptLimiter limiter;

    @BeforeEach
    void setUp() {
        limiter = new RedisPasswordChangeAttemptLimiter(redisTemplate, MemberLimitProperties.defaults());
    }

    @Test
    void tenthFailureBlocksForFifteenMinutesAndCounterLastsADayFromTheLastFailure() {
        for (int i = 0; i < 9; i++) {
            assertThat(limiter.recordFailure(42L).blocked()).isFalse();
        }
        assertThat(redisTemplate.getExpire("auth:pwchange:fail:42")).isBetween(86_000L, 86_400L);

        FailureOutcome tenth = limiter.recordFailure(42L);

        assertThat(tenth.blocked()).isTrue();
        assertThat(tenth.retryAfter().toMinutes()).isBetween(14L, 15L);
        assertThat(limiter.blockedFor(42L)).isPresent();
        assertThat(limiter.blockedFor(7L)).isEmpty();
    }

    @Test
    void successResetsTheCounterAndLoginCountersAreSeparate() {
        limiter.recordFailure(42L);
        limiter.recordFailure(42L);

        limiter.recordSuccess(42L);

        assertThat(redisTemplate.hasKey("auth:pwchange:fail:42")).isFalse();
        assertThat(redisTemplate.keys("auth:login:*")).isEmpty();
    }
}
