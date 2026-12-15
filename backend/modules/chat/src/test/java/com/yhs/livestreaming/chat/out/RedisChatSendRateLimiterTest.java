package com.yhs.livestreaming.chat.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.chat.app.ChatRateLimitProperties;
import com.yhs.livestreaming.chat.app.ChatRateLimitProperties.Window;
import com.yhs.livestreaming.chat.app.ChatSendRateLimitUnavailableException;
import com.yhs.livestreaming.chat.app.ChatSendRateLimiter;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

/**
 * 전송 제한 Redis 어댑터의 인자·결과 해석(CH-D025 (2)~(4), CH-D027 (2)). Redis 호출은 대역이다. 실제 Lua 동작은
 * {@link RedisChatSendRateLimitScriptTest}가 맡는다.
 */
class RedisChatSendRateLimiterTest {

    private static final UUID ATTEMPT = UUID.fromString("0b9f8a1e-7c55-4d0e-9a8f-1c2d3e4f5a6b");
    private static final ChatRateLimitProperties PROPS = new ChatRateLimitProperties(
            new Window(2, Duration.ofSeconds(1)), new Window(10, Duration.ofNanos(10_000_500_000L)));

    private final FakeRedis redis = new FakeRedis();
    private final RedisChatSendRateLimiter limiter = new RedisChatSendRateLimiter(redis, PROPS, () -> ATTEMPT);

    @Test
    void passesMemberKeyAttemptIdWindowsInMicrosRoundedUpTtlAndNoFixedTime() {
        redis.result = List.of(1L, 1L);

        assertThat(limiter.tryAcquire(42L)).isTrue();

        assertThat(redis.calls).isEqualTo(1);
        assertThat(redis.keys).containsExactly("chat:send-rate:42");
        // 회원 키 하나(방송 ID 없음), 시도별 UUID, 짧은 창(한도·µs), 긴 창(한도·µs), TTL(ms 올림), 고정 시각 없음(Redis TIME)
        assertThat(redis.args).containsExactly(ATTEMPT.toString(), "2", "1000000", "10", "10000500", "10001", "");
    }

    @Test
    void rejectedResultIsFalse() {
        redis.result = List.of(0L, 10L);

        assertThat(limiter.tryAcquire(42L)).isFalse();
    }

    @Test
    void nullResultIsUnavailable() {
        redis.result = null;

        assertUnavailable("null-result");
    }

    @Test
    void unexpectedResultShapeIsUnavailable() {
        for (Object unexpected : new Object[] {List.of(), List.of(1L), List.of(2L, 1L), List.of("1", 1L),
                List.of(1L, 1L, 1L), "OK"}) {
            redis.result = unexpected;
            redis.calls = 0;

            assertUnavailable("unexpected-result");
        }
    }

    @Test
    void redisFailureIsUnavailableOnceWithExceptionTypeOnly() {
        redis.failure = new RedisConnectionFailureException("connect to 10.0.0.1:6379 password=secret");

        assertThatThrownBy(() -> limiter.tryAcquire(42L))
                .isInstanceOfSatisfying(ChatSendRateLimitUnavailableException.class, ex -> {
                    assertThat(ex.failureType()).isEqualTo(RedisConnectionFailureException.class.getName());
                    assertThat(ex.getMessage()).doesNotContain("secret").doesNotContain("10.0.0.1");
                    assertThat(ex.getCause()).isNull(); // 원본 예외 메시지가 로그로 새지 않게 붙이지 않는다
                });
        assertThat(redis.calls).isEqualTo(1); // 자동 재호출 없음
    }

    /** Spring이 DataAccessException으로 바꾸지 않는 오류(예: 연결 팩토리 중지)도 통과시키거나 내부 오류로 흘리지 않는다. */
    @Test
    void untranslatedRedisClientFailureIsAlsoUnavailable() {
        redis.failure = new IllegalStateException("LettuceConnectionFactory has been STOPPED");

        assertUnavailable(IllegalStateException.class.getName());
    }

    @Test
    void attemptIdsAreNewForEveryCallInProduction() {
        RedisChatSendRateLimiter production = new RedisChatSendRateLimiter(redis, PROPS);
        redis.result = List.of(1L, 1L);
        List<String> ids = new ArrayList<>();

        production.tryAcquire(1L);
        ids.add(redis.args.get(0));
        production.tryAcquire(1L);
        ids.add(redis.args.get(0));

        assertThat(ids).doesNotHaveDuplicates().allSatisfy(id -> UUID.fromString(id));
    }

    @Test
    void publicApiHasNoTimeArgument() {
        assertThat(ChatSendRateLimiter.class.getMethods()).singleElement().satisfies(method -> {
            assertThat(method.getName()).isEqualTo("tryAcquire");
            assertThat(method.getParameterTypes()).containsExactly(long.class);
        });
        assertThat(Arrays.stream(RedisChatSendRateLimiter.class.getDeclaredMethods())
                .filter(method -> Modifier.isPublic(method.getModifiers())).map(Method::getName))
                .containsExactly("tryAcquire");
        assertThat(Arrays.stream(RedisChatSendRateLimiter.class.getConstructors())
                .flatMap(constructor -> Arrays.stream(constructor.getParameterTypes())))
                .doesNotContain(java.time.Clock.class, java.util.function.LongSupplier.class);
    }

    private void assertUnavailable(String failureType) {
        assertThatThrownBy(() -> limiter.tryAcquire(42L))
                .isInstanceOfSatisfying(ChatSendRateLimitUnavailableException.class,
                        ex -> assertThat(ex.failureType()).isEqualTo(failureType));
        assertThat(redis.calls).isEqualTo(1);
    }

    /** 스크립트 실행만 흉내 내는 Redis 대역. 받은 키·인자를 남기고 정한 결과나 예외를 낸다. */
    private static final class FakeRedis extends StringRedisTemplate {

        private Object result;
        private RuntimeException failure;
        private int calls;
        private List<String> keys;
        private List<String> args;

        @Override
        @SuppressWarnings("unchecked")
        public <T> T execute(RedisScript<T> script, List<String> keys, Object... args) {
            calls++;
            this.keys = keys;
            this.args = Arrays.stream(args).map(String.class::cast).toList();
            if (failure != null) {
                throw failure;
            }
            return (T) result;
        }
    }
}
