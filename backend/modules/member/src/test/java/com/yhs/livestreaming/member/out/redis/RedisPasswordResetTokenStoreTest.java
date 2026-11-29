package com.yhs.livestreaming.member.out.redis;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.member.app.credential.PasswordResetTokenStore.IssueResult;
import com.yhs.livestreaming.member.app.limit.MemberLimitProperties;
import java.util.OptionalLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.data.redis.test.autoconfigure.DataRedisTest;

/**
 * MB-T076: 재설정 토큰 발급·조회·폐기(MB-D034). 해시만 30분 저장, 회원당 유효 토큰 하나, 회원 단위 60초 간격·1시간 5회·24시간
 * 20회.
 */
@DataRedisTest
class RedisPasswordResetTokenStoreTest extends RedisTestSupport {

    private static final String HASH_1 = "1".repeat(64);
    private static final String HASH_2 = "2".repeat(64);

    private RedisPasswordResetTokenStore store;

    @BeforeEach
    void setUp() {
        store = new RedisPasswordResetTokenStore(redisTemplate, MemberLimitProperties.defaults());
    }

    @Test
    void issueStoresOnlyTheHashForThirtyMinutesWithAPointer() {
        assertThat(store.issue(42L, HASH_1)).isEqualTo(IssueResult.ISSUED);

        assertThat(redisTemplate.opsForHash().get("auth:pwreset:" + HASH_1, "memberId")).isEqualTo("42");
        assertThat(redisTemplate.getExpire("auth:pwreset:" + HASH_1)).isBetween(1790L, 1800L);
        assertThat(redisTemplate.opsForValue().get("auth:pwreset:member:42:current")).isEqualTo(HASH_1);
        assertThat(store.findMember(HASH_1)).isEqualTo(OptionalLong.of(42L));
    }

    @Test
    void newTokenInvalidatesThePreviousOne() {
        store.issue(42L, HASH_1);
        redisTemplate.delete("auth:pwreset:member:42:last-issued"); // 60초 간격만 넘긴 것으로 친다

        assertThat(store.issue(42L, HASH_2)).isEqualTo(IssueResult.ISSUED);

        assertThat(redisTemplate.hasKey("auth:pwreset:" + HASH_1)).isFalse();
        assertThat(store.findMember(HASH_1)).isEmpty();
        assertThat(store.findMember(HASH_2)).isEqualTo(OptionalLong.of(42L));
    }

    @Test
    void secondRequestWithinSixtySecondsIsLimitedAndKeepsTheFirstToken() {
        store.issue(42L, HASH_1);

        assertThat(store.issue(42L, HASH_2)).isEqualTo(IssueResult.LIMITED);

        assertThat(store.findMember(HASH_1)).isEqualTo(OptionalLong.of(42L));
        assertThat(redisTemplate.hasKey("auth:pwreset:" + HASH_2)).isFalse();
    }

    @Test
    void fivePerHourAndTwentyPerDay() {
        for (int i = 0; i < 5; i++) {
            redisTemplate.delete("auth:pwreset:member:42:last-issued");
            assertThat(store.issue(42L, Integer.toString(i).repeat(64))).isEqualTo(IssueResult.ISSUED);
        }
        redisTemplate.delete("auth:pwreset:member:42:last-issued");
        assertThat(store.issue(42L, "h".repeat(64))).isEqualTo(IssueResult.LIMITED);

        redisTemplate.opsForValue().set("auth:pwreset:member:7:issue:24h", "20");
        assertThat(store.issue(7L, "d".repeat(64))).isEqualTo(IssueResult.LIMITED);
    }

    @Test
    void tokenThatIsNoLongerCurrentIsNotFound() {
        store.issue(42L, HASH_1);
        redisTemplate.opsForValue().set("auth:pwreset:member:42:current", HASH_2);

        assertThat(store.findMember(HASH_1)).isEmpty();
    }

    @Test
    void discardRemovesTheTokenAndItsPointer() {
        store.issue(42L, HASH_1);

        store.discard(HASH_1);

        assertThat(redisTemplate.hasKey("auth:pwreset:" + HASH_1)).isFalse();
        assertThat(redisTemplate.hasKey("auth:pwreset:member:42:current")).isFalse();
    }
}
