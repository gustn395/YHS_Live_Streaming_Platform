package com.yhs.livestreaming.donation.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import com.yhs.livestreaming.donation.app.DonationOrderProperties;
import com.yhs.livestreaming.donation.app.DonationOrderProperties.RateLimit;
import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import com.yhs.livestreaming.global.error.TooManyRequestsException;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.testcontainers.containers.GenericContainer;

/** DN-T041(DN-D022): 주문 생성 요청 제한을 실제 Redis(Testcontainers, G-D009)에서 본다. 비정상 결과 해석만 대역을 쓴다. */
class RedisDonationOrderRateLimiterTest {

    private static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379);
    private static final String KEY = "donation:order-rate:42";
    private static LettuceConnectionFactory factory;
    private static StringRedisTemplate redis;

    private final RedisDonationOrderRateLimiter limiter = limiter(10, Duration.ofMinutes(10));

    @BeforeAll
    static void startRedis() {
        REDIS.start();
        factory = connect(REDIS.getHost(), REDIS.getMappedPort(6379));
        redis = new StringRedisTemplate(factory);
    }

    @AfterAll
    static void stopRedis() {
        factory.destroy();
        REDIS.stop();
    }

    @BeforeEach
    void flush() {
        redis.execute((RedisCallback<Object>) connection -> {
            connection.serverCommands().flushDb();
            return null;
        });
    }

    private static LettuceConnectionFactory connect(String host, int port) {
        LettuceConnectionFactory connection = new LettuceConnectionFactory(new RedisStandaloneConfiguration(host, port));
        connection.afterPropertiesSet();
        connection.start();
        return connection;
    }

    private static RedisDonationOrderRateLimiter limiter(int limit, Duration window) {
        return new RedisDonationOrderRateLimiter(redis,
                new DonationOrderProperties(Duration.ofMinutes(30), new RateLimit(limit, window)));
    }

    private static long ttlMillis() {
        return redis.execute((RedisCallback<Long>) connection -> connection.keyCommands().pTtl(KEY.getBytes()));
    }

    @Test
    void allowsTenRequestsAndRejectsTheEleventhWithTheRemainingTime() {
        for (int i = 0; i < 10; i++) {
            assertThatCode(() -> limiter.acquire(42)).doesNotThrowAnyException();
        }

        assertThatThrownBy(() -> limiter.acquire(42)).isInstanceOfSatisfying(TooManyRequestsException.class, e -> {
            assertThat(e.errorCode()).isEqualTo(CommonErrorCode.TOO_MANY_REQUESTS);
            assertThat(e.retryAfter()).isGreaterThan(Duration.ofMinutes(9)).isLessThanOrEqualTo(Duration.ofMinutes(10));
        });
    }

    @Test
    void otherMembersAreCountedSeparately() {
        RedisDonationOrderRateLimiter one = limiter(1, Duration.ofMinutes(10));
        one.acquire(42);

        assertThatCode(() -> one.acquire(43)).doesNotThrowAnyException();
        assertThatThrownBy(() -> one.acquire(42)).isInstanceOf(TooManyRequestsException.class);
    }

    /** TTL을 줄여 놓고 다시 불러, 허용된 요청도 거부된 요청도 창을 늘리지 않는지 본다. */
    @Test
    void firstRequestSetsTheTtlAndLaterRequestsDoNotExtendIt() {
        RedisDonationOrderRateLimiter two = limiter(2, Duration.ofMinutes(10));
        two.acquire(42);
        assertThat(ttlMillis()).isBetween(590_000L, 600_000L);
        redis.expire(KEY, Duration.ofSeconds(60));

        two.acquire(42);
        assertThat(ttlMillis()).as("허용된 요청 뒤").isBetween(1L, 60_000L);
        assertThatThrownBy(() -> two.acquire(42)).isInstanceOf(TooManyRequestsException.class);
        assertThat(ttlMillis()).as("거부된 요청 뒤").isBetween(1L, 60_000L);
    }

    @Test
    void counterWithoutTtlIsRepairedInsteadOfBlockingForever() {
        redis.opsForValue().set(KEY, "10");

        assertThatThrownBy(() -> limiter.acquire(42)).isInstanceOf(TooManyRequestsException.class);

        assertThat(ttlMillis()).isBetween(590_000L, 600_000L);
    }

    @Test
    void newWindowStartsAfterTheOldOneEnds() throws Exception {
        RedisDonationOrderRateLimiter one = limiter(1, Duration.ofMinutes(10));
        one.acquire(42);
        assertThatThrownBy(() -> one.acquire(42)).isInstanceOf(TooManyRequestsException.class);

        redis.expire(KEY, Duration.ofMillis(50)); // 창이 끝나는 시점만 앞당긴다. 앞의 거부 확인은 실행 속도와 무관하다
        Thread.sleep(200);

        assertThatCode(() -> one.acquire(42)).doesNotThrowAnyException();
        assertThat(ttlMillis()).isBetween(590_000L, 600_000L);
    }

    @Test
    void concurrentRequestsNeverExceedTheLimit() throws Exception {
        int requests = 50;
        ExecutorService pool = Executors.newFixedThreadPool(requests);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Boolean>> results = IntStream.range(0, requests).mapToObj(i -> pool.submit(() -> {
                start.await();
                try {
                    limiter.acquire(42);
                    return true;
                } catch (TooManyRequestsException rejected) {
                    return false;
                }
            })).toList();
            start.countDown();
            int allowed = 0;
            for (Future<Boolean> result : results) {
                allowed += result.get() ? 1 : 0;
            }
            assertThat(allowed).isEqualTo(10);
            assertThat(redis.opsForValue().get(KEY)).isEqualTo("50");
            assertThat(ttlMillis()).isBetween(1L, 600_000L);
        } finally {
            pool.shutdownNow();
        }
    }

    private static void assertUnavailable(RedisDonationOrderRateLimiter target) {
        Throwable thrown = catchThrowable(() -> target.acquire(42));
        assertThat(thrown).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.errorCode()).isEqualTo(CommonErrorCode.RATE_LIMIT_UNAVAILABLE));
    }

    @Test
    void unreachableRedisIsUnavailable() {
        LettuceConnectionFactory dead = connect("127.0.0.1", 9);
        try {
            assertUnavailable(new RedisDonationOrderRateLimiter(new StringRedisTemplate(dead),
                    new DonationOrderProperties(null, null)));
        } finally {
            dead.destroy();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void nullOrUnexpectedResultsAreUnavailable() {
        StringRedisTemplate odd = mock(StringRedisTemplate.class);
        for (List<?> result : Arrays.asList(null, List.of(), List.of(1L), List.of(2L, 1L), List.of("1", 1L))) {
            given(odd.execute(any(RedisScript.class), anyList(), any(), any())).willReturn(result);
            assertUnavailable(new RedisDonationOrderRateLimiter(odd, new DonationOrderProperties(null, null)));
        }
    }
}
