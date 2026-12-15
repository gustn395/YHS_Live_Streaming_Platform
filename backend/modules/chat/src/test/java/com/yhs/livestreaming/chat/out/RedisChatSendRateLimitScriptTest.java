package com.yhs.livestreaming.chat.out;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.chat.app.ChatRateLimitProperties;
import com.yhs.livestreaming.chat.app.ChatRateLimitProperties.Window;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.Callable;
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
import org.testcontainers.containers.GenericContainer;

/**
 * 전송 제한 Lua를 실제 Redis(Testcontainers, G-D009)에서 확인한다(CH-T020 (2)~(4), CH-D025 (2)·(3)).
 *
 * <p>경계 검증은 같은 스크립트를 고정 시각 인자로 직접 실행한다(④ DQ1). 운영 어댑터는 시각 인자를 비워 Redis {@code TIME}을 쓰며, 그
 * 경로는 아래 어댑터 테스트(동시 요청·실제 시각)가 확인한다. 점수는 Unix 마이크로초(현재 약 1.8 × 10^15)이고 double로 정확히 나타낼 수
 * 있는 2^53 안이다.
 */
class RedisChatSendRateLimitScriptTest {

    private static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379);
    private static LettuceConnectionFactory factory;
    private static StringRedisTemplate redis;

    /** 실제와 같은 크기의 고정 시각(µs). 끝자리가 0이 아니어서 정밀도 손실을 드러낸다. */
    private static final long T = 1_765_000_000_123_457L;
    private static final String KEY = "chat:send-rate:1";
    private static final long SHORT = 1_000_000L;
    private static final long LONG = 10_000_000L;

    @BeforeAll
    static void startRedis() {
        REDIS.start();
        factory = new LettuceConnectionFactory(new RedisStandaloneConfiguration(REDIS.getHost(),
                REDIS.getMappedPort(6379)));
        factory.afterPropertiesSet();
        factory.start();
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

    /** 스크립트를 고정 시각으로 실행한다. 한도 2/1s·10/10s, TTL 10초. */
    private boolean attempt(String key, String attemptId, long nowMicros) {
        return attempt(key, attemptId, nowMicros, 2, 10, 10_000L);
    }

    private boolean attempt(String key, String attemptId, long nowMicros, int shortLimit, int longLimit, long ttlMillis) {
        List<?> result = redis.execute(RedisChatSendRateLimiter.SCRIPT, List.of(key), attemptId,
                Integer.toString(shortLimit), Long.toString(SHORT), Integer.toString(longLimit), Long.toString(LONG),
                Long.toString(ttlMillis), Long.toString(nowMicros));
        assertThat(result).hasSize(2);
        return ((Number) result.get(0)).longValue() == 1L;
    }

    private long size(String key) {
        return redis.opsForZSet().zCard(key);
    }

    private long pttl(String key) {
        return redis.execute((RedisCallback<Long>) connection -> connection.keyCommands().pTtl(key.getBytes()));
    }

    // ---- 짧은 창 경계 (CH-T020 (2)) ----

    @Test
    void shortWindowAllowsTwoAndExcludesTheEntryExactlyAtTheBoundary() {
        assertThat(attempt(KEY, "a", T)).isTrue();
        assertThat(attempt(KEY, "b", T + 1)).isTrue();
        assertThat(attempt(KEY, "c", T + 2)).isFalse();

        assertThat(attempt(KEY, "d", T + SHORT - 1)).as("경계 직전: a(T)가 아직 창 안").isFalse();
        assertThat(attempt(KEY, "e", T + SHORT)).as("경계 정확: a(T) = now - window는 제외").isTrue();
        assertThat(attempt(KEY, "f", T + SHORT)).as("b·e가 창 안").isFalse();
        assertThat(attempt(KEY, "g", T + 1 + SHORT)).as("경계 직후: b 제외").isTrue();
    }

    // ---- 긴 창 경계 (CH-T020 (2)) ----

    @Test
    void longWindowAllowsTenAndExcludesTheEntryExactlyAtTheBoundary() {
        for (int k = 0; k < 10; k++) { // 1초에 한 건씩: 짧은 창에는 걸리지 않는다
            assertThat(attempt(KEY, "m" + k, T + k * SHORT)).as("시도 %d", k).isTrue();
        }
        assertThat(attempt(KEY, "x", T + 9 * SHORT + 500_000)).isFalse();
        assertThat(attempt(KEY, "y", T + LONG - 1)).as("경계 직전: m0(T)가 아직 창 안").isFalse();
        assertThat(attempt(KEY, "z", T + LONG)).as("경계 정확: m0 제외").isTrue();
        assertThat(attempt(KEY, "w", T + LONG + 1)).as("경계 직후: m1~m9·z가 창 안").isFalse();
        assertThat(size(KEY)).isEqualTo(10);
    }

    // ---- 동시·덮어쓰기·회원 독립 (CH-T020 (3)) ----

    @Test
    void sameTimestampAttemptsDoNotOverwriteEachOther() {
        assertThat(attempt(KEY, "first", T)).isTrue();
        assertThat(attempt(KEY, "second", T)).isTrue();

        assertThat(size(KEY)).isEqualTo(2);
        assertThat(attempt(KEY, "third", T)).isFalse();
    }

    @Test
    void scoresKeepFullMicrosecondPrecision() {
        attempt(KEY, "p", T);

        assertThat(redis.opsForZSet().score(KEY, "p")).isEqualTo((double) T);
        assertThat(Long.toString(redis.opsForZSet().score(KEY, "p").longValue())).isEqualTo(Long.toString(T));
    }

    @Test
    void exhaustingOneMemberDoesNotAffectAnother() {
        attempt(KEY, "a", T);
        attempt(KEY, "b", T);
        assertThat(attempt(KEY, "c", T)).isFalse();

        assertThat(attempt("chat:send-rate:2", "a", T)).isTrue();
    }

    // ---- TTL·기록 (CH-T020 (4)) ----

    @Test
    void allowedAttemptSetsTtlToLongWindow() {
        attempt(KEY, "a", T);

        assertThat(pttl(KEY)).isBetween(1L, 10_000L);
    }

    @Test
    void rejectedAttemptAddsNothingAndDoesNotExtendTtlButStillDropsExpiredEntries() {
        attempt(KEY, "a", T, 2, 10, 60_000L);
        attempt(KEY, "b", T, 2, 10, 60_000L);
        redis.opsForZSet().add(KEY, "stale", (double) (T - LONG)); // 긴 창 경계 정확 = 만료
        redis.expire(KEY, Duration.ofSeconds(5));
        long before = pttl(KEY);

        assertThat(attempt(KEY, "c", T, 2, 10, 60_000L)).isFalse();

        assertThat(redis.opsForZSet().score(KEY, "c")).isNull();
        assertThat(redis.opsForZSet().score(KEY, "stale")).isNull();
        assertThat(size(KEY)).isEqualTo(2);
        assertThat(pttl(KEY)).isLessThanOrEqualTo(before).isPositive();
    }

    @Test
    void entriesNeverExceedLongLimit() {
        for (int i = 0; i < 30; i++) {
            attempt(KEY, "n" + i, T, 100, 10, 10_000L);
        }

        assertThat(size(KEY)).isEqualTo(10);
    }

    @Test
    void keyExpiresNaturallyWhenNoFurtherAttempts() throws InterruptedException {
        attempt(KEY, "a", T, 2, 10, 200L);
        assertThat(redis.hasKey(KEY)).isTrue();

        Instant limit = Instant.now().plusSeconds(3);
        while (Boolean.TRUE.equals(redis.hasKey(KEY)) && Instant.now().isBefore(limit)) {
            Thread.sleep(50);
        }
        assertThat(redis.hasKey(KEY)).isFalse();
    }

    // ---- 운영 어댑터: 실제 Redis 시각·동시 요청 (CH-T020 (3)) ----

    @Test
    void adapterUsesRedisTimeAndConcurrentAttemptsCannotExceedTheLimit() throws Exception {
        RedisChatSendRateLimiter adapter = new RedisChatSendRateLimiter(redis, new ChatRateLimitProperties(
                new Window(2, Duration.ofSeconds(30)), new Window(10, Duration.ofSeconds(60)))); // 느린 환경에서도 창 안에 끝나게
        int threads = 20;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<Boolean>> results = IntStream.range(0, threads).mapToObj(i -> pool.submit((Callable<Boolean>) () -> {
                start.await();
                return adapter.tryAcquire(77L);
            })).toList();
            start.countDown();
            long allowed = 0;
            for (Future<Boolean> result : results) {
                allowed += result.get() ? 1 : 0;
            }
            assertThat(allowed).isEqualTo(2);
        } finally {
            pool.shutdownNow();
        }
        String key = "chat:send-rate:77";
        assertThat(size(key)).isEqualTo(2);
        long redisNowMicros = redis.execute((RedisCallback<Long>) connection -> connection.serverCommands().time())
                * 1_000L;
        redis.opsForZSet().rangeWithScores(key, 0, -1).forEach(entry ->
                assertThat(entry.getScore()).isBetween((double) (redisNowMicros - 30_000_000L), (double) redisNowMicros + 1_000));
    }
}
