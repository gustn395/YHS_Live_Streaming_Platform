package com.yhs.livestreaming.member.out.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.global.auth.LoginSessionStatus;
import com.yhs.livestreaming.global.auth.LoginSessionStoreUnavailableException;
import com.yhs.livestreaming.member.app.credential.CredentialChangeStore.Result;
import com.yhs.livestreaming.member.app.session.NewLoginSession;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.redis.test.autoconfigure.DataRedisTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

/**
 * MB-T070(전체 폐기)·MB-T078(자격 Lua): 비밀번호 변경·재설정의 Redis 자격 처리(MB-D032, MB-D035 ①⑤).
 */
@DataRedisTest
@Import({RedisLoginSessionStore.class, RedisCredentialChangeStore.class, RedisCredentialChangeStoreTest.ClockConfig.class})
class RedisCredentialChangeStoreTest extends RedisTestSupport {

    private static final long MEMBER = 42L;
    private static final long OTHER_MEMBER = 7L;
    private static final String CURRENT = "C".repeat(43);
    private static final String SECOND = "D".repeat(43);
    private static final String THIRD = "E".repeat(43);
    private static final String FOREIGN = "F".repeat(43);
    private static final String INDEX = "auth:member:42:sessions";
    private static final String TOKEN_HASH = "t".repeat(64);
    private static final String TOKEN_KEY = "auth:pwreset:" + TOKEN_HASH;
    private static final String TOKEN_POINTER = "auth:pwreset:member:42:current";

    @Autowired
    private RedisLoginSessionStore sessions;

    @Autowired
    private RedisCredentialChangeStore store;

    private void session(String sid, long memberId, char hashChar) {
        sessions.create(new NewLoginSession(sid, memberId, String.valueOf(hashChar).repeat(64),
                Instant.now().plus(Duration.ofDays(7)).truncatedTo(ChronoUnit.MILLIS)));
    }

    private void resetToken(long memberId, String tokenHash) {
        redisTemplate.opsForHash().put("auth:pwreset:" + tokenHash, "memberId", Long.toString(memberId));
        redisTemplate.opsForValue().set("auth:pwreset:member:" + memberId + ":current", tokenHash);
    }

    private void otpChallenge(long memberId, String challengeId) {
        redisTemplate.opsForHash().put("auth:otp:challenge:" + challengeId, "memberId", Long.toString(memberId));
        redisTemplate.opsForValue().set("auth:otp:member:" + memberId + ":current", challengeId);
    }

    @Test
    void changeRevokesEveryOtherSessionOfTheMemberAndKeepsTheCurrentOne() { // MB-T070·MB-T078
        session(CURRENT, MEMBER, 'a');
        session(SECOND, MEMBER, 'b');
        session(THIRD, MEMBER, 'c');
        session(FOREIGN, OTHER_MEMBER, 'f');

        assertThat(store.applyChange(MEMBER, CURRENT)).isEqualTo(Result.APPLIED);

        assertThat(sessions.verify(CURRENT, MEMBER)).isEqualTo(LoginSessionStatus.ACTIVE);
        assertThat(sessions.verify(SECOND, MEMBER)).isEqualTo(LoginSessionStatus.NOT_FOUND);
        assertThat(sessions.verify(THIRD, MEMBER)).isEqualTo(LoginSessionStatus.NOT_FOUND);
        assertThat(redisTemplate.hasKey("auth:refresh:" + "b".repeat(64))).isFalse();
        assertThat(redisTemplate.hasKey("auth:refresh:" + "a".repeat(64))).isTrue();
        assertThat(sessions.verify(FOREIGN, OTHER_MEMBER)).isEqualTo(LoginSessionStatus.ACTIVE);
        assertThat(redisTemplate.opsForSet().members(INDEX)).containsExactly(CURRENT);
    }

    @Test
    void staleAndForeignSidsInTheIndexAreOnlyRemovedFromTheIndex() { // MB-T070: 만료 sid·다른 회원 sid
        session(CURRENT, MEMBER, 'a');
        session(FOREIGN, OTHER_MEMBER, 'f');
        redisTemplate.opsForSet().add(INDEX, "gone-sid", FOREIGN);

        store.applyChange(MEMBER, CURRENT);

        assertThat(sessions.verify(FOREIGN, OTHER_MEMBER)).isEqualTo(LoginSessionStatus.ACTIVE);
        assertThat(redisTemplate.opsForSet().members(INDEX)).containsExactly(CURRENT);
    }

    @Test
    void changeAlsoInvalidatesTheOtpChallengeAndAnyResetToken() { // MB-D035 ①, MB-D034
        session(CURRENT, MEMBER, 'a');
        otpChallenge(MEMBER, "ch-1");
        resetToken(MEMBER, TOKEN_HASH);

        store.applyChange(MEMBER, CURRENT);

        assertThat(redisTemplate.hasKey("auth:otp:challenge:ch-1")).isFalse();
        assertThat(redisTemplate.hasKey("auth:otp:member:42:current")).isFalse();
        assertThat(redisTemplate.hasKey(TOKEN_KEY)).isFalse();
        assertThat(redisTemplate.hasKey(TOKEN_POINTER)).isFalse();
    }

    @Test
    void missingForeignOrOldFormatCurrentSessionChangesNothing() { // MB-T078: 확인 실패면 아무것도 쓰지 않음
        session(SECOND, MEMBER, 'b');
        session(FOREIGN, OTHER_MEMBER, 'f');
        otpChallenge(MEMBER, "ch-1");
        redisTemplate.opsForHash().put("auth:session:" + THIRD, "memberId", "42"); // 형식 표지 없음

        assertThat(store.applyChange(MEMBER, CURRENT)).isEqualTo(Result.CURRENT_SESSION_MISSING);
        assertThat(store.applyChange(MEMBER, FOREIGN)).isEqualTo(Result.CURRENT_SESSION_MISSING);
        assertThat(store.applyChange(MEMBER, THIRD)).isEqualTo(Result.CURRENT_SESSION_MISSING);

        assertThat(sessions.verify(SECOND, MEMBER)).isEqualTo(LoginSessionStatus.ACTIVE);
        assertThat(redisTemplate.hasKey("auth:otp:challenge:ch-1")).isTrue();
    }

    @Test
    void resetConsumesTheCurrentTokenAndRevokesEverySessionOfTheMember() { // MB-T070·MB-T078
        session(CURRENT, MEMBER, 'a');
        session(SECOND, MEMBER, 'b');
        session(FOREIGN, OTHER_MEMBER, 'f');
        resetToken(MEMBER, TOKEN_HASH);
        otpChallenge(MEMBER, "ch-1");

        assertThat(store.applyReset(MEMBER, TOKEN_HASH)).isEqualTo(Result.APPLIED);

        assertThat(sessions.verify(CURRENT, MEMBER)).isEqualTo(LoginSessionStatus.NOT_FOUND);
        assertThat(sessions.verify(SECOND, MEMBER)).isEqualTo(LoginSessionStatus.NOT_FOUND);
        assertThat(sessions.verify(FOREIGN, OTHER_MEMBER)).isEqualTo(LoginSessionStatus.ACTIVE);
        assertThat(redisTemplate.hasKey(TOKEN_KEY)).isFalse();
        assertThat(redisTemplate.hasKey(TOKEN_POINTER)).isFalse();
        assertThat(redisTemplate.hasKey("auth:otp:challenge:ch-1")).isFalse();
        assertThat(redisTemplate.hasKey(INDEX)).isFalse();
    }

    @Test
    void replacedForeignOrMissingTokenChangesNothing() { // MB-T078
        session(CURRENT, MEMBER, 'a');
        resetToken(MEMBER, TOKEN_HASH);
        redisTemplate.opsForHash().put("auth:pwreset:" + "o".repeat(64), "memberId", "42"); // 포인터가 가리키지 않는 이전 토큰
        resetToken(OTHER_MEMBER, "x".repeat(64));

        assertThat(store.applyReset(MEMBER, "o".repeat(64))).isEqualTo(Result.TOKEN_INVALID);
        assertThat(store.applyReset(MEMBER, "x".repeat(64))).isEqualTo(Result.TOKEN_INVALID);
        assertThat(store.applyReset(MEMBER, "z".repeat(64))).isEqualTo(Result.TOKEN_INVALID);

        assertThat(sessions.verify(CURRENT, MEMBER)).isEqualTo(LoginSessionStatus.ACTIVE);
        assertThat(redisTemplate.hasKey(TOKEN_KEY)).isTrue();
    }

    @Test
    void theSameTokenUsedConcurrentlySucceedsOnlyOnce() throws Exception { // MB-T078
        resetToken(MEMBER, TOKEN_HASH);
        ExecutorService pool = Executors.newFixedThreadPool(4);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Result>> results = new ArrayList<>();
        try {
            for (int i = 0; i < 4; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    return store.applyReset(MEMBER, TOKEN_HASH);
                }));
            }
            start.countDown();
            int applied = 0;
            for (Future<Result> result : results) {
                if (result.get(10, TimeUnit.SECONDS) == Result.APPLIED) {
                    applied++;
                }
            }
            assertThat(applied).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void wrongTypeKeysAreUnavailableAndNothingIsWritten() { // MB-D035 ⑤: 쓰기 전 자료형 확인
        session(CURRENT, MEMBER, 'a');
        session(SECOND, MEMBER, 'b');
        redisTemplate.opsForHash().put("auth:otp:member:42:current", "x", "y"); // 문자열이어야 할 포인터가 HASH

        assertThatThrownBy(() -> store.applyChange(MEMBER, CURRENT))
                .isInstanceOf(LoginSessionStoreUnavailableException.class);

        assertThat(sessions.verify(SECOND, MEMBER)).isEqualTo(LoginSessionStatus.ACTIVE);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ClockConfig {
        @Bean
        Clock clock() {
            return Clock.systemUTC();
        }
    }
}
