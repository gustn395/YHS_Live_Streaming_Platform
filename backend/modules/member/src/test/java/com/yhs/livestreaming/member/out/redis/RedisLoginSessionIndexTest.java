package com.yhs.livestreaming.member.out.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.global.auth.LoginSessionStatus;
import com.yhs.livestreaming.global.auth.LoginSessionStoreUnavailableException;
import com.yhs.livestreaming.member.app.session.LoginSessionStore.RevokeResult;
import com.yhs.livestreaming.member.app.session.LoginSessionStore.RotateResult;
import com.yhs.livestreaming.member.app.session.NewLoginSession;
import com.yhs.livestreaming.member.app.session.RefreshRotation;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.redis.test.autoconfigure.DataRedisTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

/**
 * MB-T070(색인 등록·제거·TTL)·MB-T071(세션 형식 표지): 회원별 로그인 세션 색인과 형식 표지(MB-D032).
 */
@DataRedisTest
@Import({RedisLoginSessionStore.class, RedisLoginSessionIndexTest.ClockConfig.class})
class RedisLoginSessionIndexTest extends RedisTestSupport {

    private static final String SID = "S".repeat(43);
    private static final String OTHER_SID = "T".repeat(43);
    private static final String HASH_1 = "1".repeat(64);
    private static final String HASH_2 = "2".repeat(64);
    private static final String HASH_3 = "3".repeat(64);
    private static final long MEMBER = 42L;
    private static final String INDEX = "auth:member:42:sessions";

    @Autowired
    private RedisLoginSessionStore store;

    private static Instant inDays(long days) {
        return Instant.now().plus(Duration.ofDays(days)).truncatedTo(ChronoUnit.MILLIS);
    }

    @Test
    void createRegistersSidInMemberIndexWithFormatMarkerAndSessionExpiry() { // MB-T070·MB-T071
        Instant expiresAt = inDays(7);

        store.create(new NewLoginSession(SID, MEMBER, HASH_1, expiresAt));

        assertThat(redisTemplate.opsForSet().members(INDEX)).containsExactly(SID);
        assertThat(redisTemplate.opsForHash().get("auth:session:" + SID, "fmt")).isEqualTo("2");
        assertThat(absoluteExpiry(INDEX)).isEqualTo(expiresAt.toEpochMilli());
    }

    @Test
    void indexExpiryOnlyGrowsWithLaterSessions() { // MB-T070: TTL 단축 방지
        Instant later = inDays(7);
        Instant earlier = inDays(3);
        store.create(new NewLoginSession(SID, MEMBER, HASH_1, later));

        store.create(new NewLoginSession(OTHER_SID, MEMBER, HASH_2, earlier));

        assertThat(redisTemplate.opsForSet().members(INDEX)).containsExactlyInAnyOrder(SID, OTHER_SID);
        assertThat(absoluteExpiry(INDEX)).isEqualTo(later.toEpochMilli());
    }

    @Test
    void createPrunesDeadSidsButKeepsLiveSessionsOfTheMember() { // PR #37 CodeRabbit, MB-D032
        store.create(new NewLoginSession(SID, MEMBER, HASH_1, inDays(7)));                 // 살아 있는 같은 회원 세션
        store.create(new NewLoginSession(OTHER_SID, 7L, HASH_2, inDays(7)));               // 다른 회원의 실제 세션
        redisTemplate.opsForSet().add(INDEX, "gone-sid", "string-sid", "old-format-sid", OTHER_SID);
        redisTemplate.opsForValue().set("auth:session:string-sid", "not-a-hash");          // HASH가 아닌 세션 키
        redisTemplate.opsForHash().put("auth:session:old-format-sid", "memberId", "42");  // 형식 표지 없음
        String newSid = "N".repeat(43);

        store.create(new NewLoginSession(newSid, MEMBER, HASH_3, inDays(7)));

        assertThat(redisTemplate.opsForSet().members(INDEX)).containsExactlyInAnyOrder(SID, newSid);
        // 정리는 색인에서만 뺀다: 실제 세션·키는 지우지 않는다
        assertThat(store.verify(OTHER_SID, 7L)).isEqualTo(LoginSessionStatus.ACTIVE);
        assertThat(redisTemplate.opsForSet().isMember("auth:member:7:sessions", OTHER_SID)).isTrue();
        assertThat(redisTemplate.opsForValue().get("auth:session:string-sid")).isEqualTo("not-a-hash");
        assertThat(redisTemplate.hasKey("auth:session:old-format-sid")).isTrue();
        assertThat(store.verify(SID, MEMBER)).isEqualTo(LoginSessionStatus.ACTIVE);
    }

    @Test
    void repeatedLoginsDoNotAccumulateExpiredSids() { // PR #37 CodeRabbit: 로그인으로 TTL이 늘어도 죽은 sid가 쌓이지 않음
        for (int i = 0; i < 5; i++) {
            String sid = Character.toString((char) ('a' + i)).repeat(43);
            store.create(new NewLoginSession(sid, MEMBER, Integer.toString(i).repeat(64), inDays(7)));
            redisTemplate.delete("auth:session:" + sid); // 자연 만료를 흉내 낸다
        }
        String last = "z".repeat(43);

        store.create(new NewLoginSession(last, MEMBER, "9".repeat(64), inDays(7)));

        assertThat(redisTemplate.opsForSet().members(INDEX)).containsExactly(last);
    }

    @Test
    void pruningDoesNotShortenTheIndexExpiry() { // MB-D032: TTL 단축 방지 유지
        Instant later = inDays(7);
        store.create(new NewLoginSession(SID, MEMBER, HASH_1, later));
        redisTemplate.delete("auth:session:" + SID);

        store.create(new NewLoginSession(OTHER_SID, MEMBER, HASH_2, inDays(3)));

        assertThat(redisTemplate.opsForSet().members(INDEX)).containsExactly(OTHER_SID);
        assertThat(absoluteExpiry(INDEX)).isEqualTo(later.toEpochMilli());
    }

    @Test
    void wrongTypeIndexKeyIsUnavailableAndNothingIsWritten() { // 쓰기 전 자료형 확인(MB-D035 ⑤)
        redisTemplate.opsForValue().set(INDEX, "not-a-set");

        assertThatThrownBy(() -> store.create(new NewLoginSession(SID, MEMBER, HASH_1, inDays(7))))
                .isInstanceOf(LoginSessionStoreUnavailableException.class);

        assertThat(redisTemplate.hasKey("auth:session:" + SID)).isFalse();
        assertThat(redisTemplate.hasKey("auth:refresh:" + HASH_1)).isFalse();
        assertThat(redisTemplate.opsForValue().get(INDEX)).isEqualTo("not-a-set");
    }

    @Test
    void logoutRevokeRemovesSidFromIndex() { // MB-T070
        store.create(new NewLoginSession(SID, MEMBER, HASH_1, inDays(7)));
        store.create(new NewLoginSession(OTHER_SID, MEMBER, HASH_2, inDays(7)));

        assertThat(store.revoke(SID, MEMBER)).isEqualTo(RevokeResult.REVOKED);

        assertThat(redisTemplate.opsForSet().members(INDEX)).containsExactly(OTHER_SID);
    }

    @Test
    void reuseDetectionRemovesSidFromIndex() { // MB-T070
        Instant exp = inDays(7);
        store.create(new NewLoginSession(SID, MEMBER, HASH_1, exp));
        store.rotate(new RefreshRotation(SID, MEMBER, HASH_1, HASH_2, exp));
        assertThat(redisTemplate.opsForSet().isMember(INDEX, SID)).isTrue(); // Rotation은 sid를 유지한다

        assertThat(store.rotate(new RefreshRotation(SID, MEMBER, HASH_1, HASH_3, exp))).isEqualTo(RotateResult.REUSED);

        assertThat(redisTemplate.opsForSet().isMember(INDEX, SID)).isFalse();
    }

    @Test
    void sessionWithoutFormatMarkerIsNotAValidSession() { // MB-T071: BE-09 이전 형식
        Instant exp = inDays(7);
        redisTemplate.opsForHash().put("auth:session:" + SID, "memberId", "42");
        redisTemplate.opsForHash().put("auth:session:" + SID, "refreshHash", HASH_1);
        redisTemplate.opsForHash().put("auth:session:" + SID, "expiresAt", Long.toString(exp.toEpochMilli()));
        redisTemplate.opsForHash().put("auth:refresh:" + HASH_1, "sid", SID);
        redisTemplate.opsForHash().put("auth:refresh:" + HASH_1, "memberId", "42");
        redisTemplate.opsForHash().put("auth:refresh:" + HASH_1, "expiresAt", Long.toString(exp.toEpochMilli()));

        assertThat(store.verify(SID, MEMBER)).isEqualTo(LoginSessionStatus.NOT_FOUND);
        assertThat(store.rotate(new RefreshRotation(SID, MEMBER, HASH_1, HASH_2, exp)))
                .isEqualTo(RotateResult.INVALID);
        assertThat(redisTemplate.hasKey("auth:refresh:" + HASH_2)).isFalse();
        assertThat(redisTemplate.opsForHash().get("auth:session:" + SID, "refreshHash")).isEqualTo(HASH_1);
    }

    private long absoluteExpiry(String key) {
        return redisTemplate.execute(new org.springframework.data.redis.core.script.DefaultRedisScript<>(
                "return redis.call('PEXPIRETIME', KEYS[1])", Long.class), java.util.List.of(key));
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ClockConfig {
        @Bean
        Clock clock() {
            return Clock.systemUTC();
        }
    }
}
