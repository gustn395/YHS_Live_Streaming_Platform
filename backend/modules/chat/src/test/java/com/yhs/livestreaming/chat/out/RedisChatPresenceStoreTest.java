package com.yhs.livestreaming.chat.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.chat.app.ChatPresenceProperties;
import com.yhs.livestreaming.chat.app.ChatPresenceUnavailableException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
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
 * CH-T027(저장소 몫): 접속 기록 Lua를 실제 Redis에서 확인한다(CH-D045). 경계는 같은 스크립트를 고정 시각 인자로 직접 실행하고, 운영
 * 어댑터는 시각 인자를 비워 Redis {@code TIME}을 쓴다.
 */
class RedisChatPresenceStoreTest {

    private static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379);
    private static final String KEY = "chat:presence:10";
    private static final long NOW = 1_765_000_000_123L;
    private static LettuceConnectionFactory factory;
    private static StringRedisTemplate redis;

    private final RedisChatPresenceStore store = new RedisChatPresenceStore(redis,
            new ChatPresenceProperties(Duration.ofSeconds(60), Duration.ofSeconds(20)));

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

    private static void replaceAt(long now, String ttl, String... ids) {
        List<String> args = new ArrayList<>(List.of(ttl, Long.toString(now)));
        args.addAll(List.of(ids));
        redis.execute(RedisChatPresenceStore.REPLACE, List.of(KEY), args.toArray());
    }

    private static Long countAt(long now) {
        return redis.execute(RedisChatPresenceStore.COUNT, List.of(KEY), Long.toString(now));
    }

    @Test
    void entryExpiringExactlyNowIsNotCounted() {
        replaceAt(NOW, "60000", "a", "b");

        assertThat(redis.opsForZSet().score(KEY, "a")).isEqualTo((double) (NOW + 60_000));
        assertThat(countAt(NOW + 59_999)).isEqualTo(2);
        assertThat(countAt(NOW + 60_000)).isZero();
        assertThat(countAt(NOW + 60_001)).isZero();
    }

    @Test
    void replaceDropsLeftoverEntriesAndSetsKeyTtl() {
        redis.opsForZSet().add(KEY, "left-by-crashed-server", 9e15);

        store.replace(10, Set.of("a", "b"));

        assertThat(redis.opsForZSet().range(KEY, 0, -1)).containsExactlyInAnyOrder("a", "b");
        assertThat(redis.getExpire(KEY, java.util.concurrent.TimeUnit.MILLISECONDS)).isBetween(50_000L, 60_000L);
        assertThat(store.count(10)).isEqualTo(2);
    }

    @Test
    void replaceWithNothingDeletesTheKey() {
        store.replace(10, Set.of("a"));
        store.replace(10, Set.of());

        assertThat(redis.hasKey(KEY)).isFalse();
        assertThat(store.count(10)).isZero();
    }

    @Test
    void unrefreshedRecordsDisappearWithTheKey() throws Exception {
        RedisChatPresenceStore shortLived = new RedisChatPresenceStore(redis,
                new ChatPresenceProperties(Duration.ofMillis(300), Duration.ofMillis(100)));
        shortLived.replace(10, Set.of("a"));
        assertThat(shortLived.count(10)).isEqualTo(1);

        Thread.sleep(600);

        assertThat(shortLived.count(10)).isZero();
        assertThat(redis.hasKey(KEY)).isFalse();
    }

    @Test
    void invalidArgumentsFailBeforeTheExistingKeyIsTouched() {
        store.replace(10, Set.of("a"));
        byte[] before = redis.dump(KEY);

        for (String ttl : new String[] {"", "abc", "0", "-1", "1.5", "nan", "inf", "9007199254740993"}) {
            assertThatThrownBy(() -> replaceAt(NOW, ttl, "b")).as("ttl=" + ttl).isInstanceOf(RuntimeException.class);
        }
        assertThatThrownBy(() -> replaceAt(NOW, "60000", "b", "")).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> redis.execute(RedisChatPresenceStore.REPLACE, List.of(KEY), "60000", "abc", "b"))
                .isInstanceOf(RuntimeException.class);

        assertThat(redis.dump(KEY)).isEqualTo(before);
        assertThat(redis.getExpire(KEY)).isPositive();
    }

    @Test
    void manyConnectionsAreWrittenInOneCall() { // Lua unpack 한도를 넘는 크기
        Set<String> ids = new java.util.HashSet<>(IntStream.range(0, 10_001).mapToObj(i -> "c-" + i).toList());

        store.replace(10, ids);

        assertThat(store.count(10)).isEqualTo(10_001);
        assertThat(redis.getExpire(KEY)).isPositive();
    }

    @Test
    void broadcastsAreSeparate() {
        store.replace(10, Set.of("a"));
        store.replace(11, Set.of("a", "b"));

        assertThat(store.count(10)).isEqualTo(1);
        assertThat(store.count(11)).isEqualTo(2);
    }

    @Test
    void redisFailureIsReportedAsUnavailableWithoutDetails() {
        redis.opsForValue().set(KEY, "wrong-type");
        assertThatThrownBy(() -> store.count(10)).isInstanceOf(ChatPresenceUnavailableException.class)
                .hasMessageNotContaining("WRONGTYPE");

        LettuceConnectionFactory closed = new LettuceConnectionFactory(new RedisStandaloneConfiguration("127.0.0.1", 1));
        closed.afterPropertiesSet();
        closed.start();
        try {
            RedisChatPresenceStore unreachable = new RedisChatPresenceStore(new StringRedisTemplate(closed),
                    new ChatPresenceProperties(null, null));
            assertThatThrownBy(() -> unreachable.replace(10, Set.of("a")))
                    .isInstanceOf(ChatPresenceUnavailableException.class).hasMessageNotContaining("127.0.0.1");
            assertThatThrownBy(() -> unreachable.count(10)).isInstanceOf(ChatPresenceUnavailableException.class);
        } finally {
            closed.destroy();
        }
    }
}
