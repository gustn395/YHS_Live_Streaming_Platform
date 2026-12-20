package com.yhs.livestreaming.member.out.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.global.auth.LoginSessionStatus;
import com.yhs.livestreaming.global.auth.LoginSessionStoreUnavailableException;
import com.yhs.livestreaming.member.app.session.LoginSessionStore.RotateResult;
import com.yhs.livestreaming.member.app.session.MemberAuthStateRevoker.Scope;
import com.yhs.livestreaming.member.app.session.NewLoginSession;
import com.yhs.livestreaming.member.app.session.RefreshRotation;
import com.yhs.livestreaming.member.app.session.RefreshTokenRecord;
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
 * MB-T086(정지)·MB-T087(해제)·MB-T088(역할 변경)·MB-T096(모든 기기 로그아웃)의 Redis 정리 범위(MB-D038, MB-D039, MB-D035 ⑤).
 * 다른 회원의 세션·Challenge·재설정 토큰은 지우지 않는다.
 * MB-T146(RF-F22): Refresh 회전과 정지가 겹칠 때. 회전은 세션(sid)을 새로 만들지 않고 현재 Refresh 해시만 바꾸며, 정지는 관리자
 * 변경 트랜잭션 안에서 이 정리를 부른다(AdminMemberChangeService). 두 Lua는 각각 원자적이므로 순서는 "회전이 먼저 끝남"과 "조회 뒤
 * 정지가 먼저 끝남" 두 가지다. 두 경우 모두 정지 뒤 쓸 수 있는 세션·Refresh가 남지 않는다.
 */
@DataRedisTest
@Import({RedisLoginSessionStore.class, RedisMemberAuthStateRevoker.class, RedisMemberAuthStateRevokerTest.ClockConfig.class})
class RedisMemberAuthStateRevokerTest extends RedisTestSupport {

    private static final long MEMBER = 42L;
    private static final long OTHER = 7L;
    private static final String FIRST = "A".repeat(43);
    private static final String SECOND = "B".repeat(43);
    private static final String FOREIGN = "F".repeat(43);
    private static final String INDEX = "auth:member:42:sessions";
    private static final String TOKEN_HASH = "t".repeat(64);

    @Autowired
    private RedisLoginSessionStore sessions;

    @Autowired
    private RedisMemberAuthStateRevoker revoker;

    private void session(String sid, long memberId, char hashChar) {
        sessions.create(new NewLoginSession(sid, memberId, String.valueOf(hashChar).repeat(64),
                Instant.now().plus(Duration.ofDays(7)).truncatedTo(ChronoUnit.MILLIS)));
    }

    private void otpChallenge(long memberId, String challengeId) {
        redisTemplate.opsForHash().put("auth:otp:challenge:" + challengeId, "memberId", Long.toString(memberId));
        redisTemplate.opsForValue().set("auth:otp:member:" + memberId + ":current", challengeId);
    }

    private void resetToken(long memberId, String tokenHash) {
        redisTemplate.opsForHash().put("auth:pwreset:" + tokenHash, "memberId", Long.toString(memberId));
        redisTemplate.opsForValue().set("auth:pwreset:member:" + memberId + ":current", tokenHash);
    }

    private void everything() {
        session(FIRST, MEMBER, 'a');
        session(SECOND, MEMBER, 'b');
        session(FOREIGN, OTHER, 'f');
        otpChallenge(MEMBER, "ch-1");
        otpChallenge(OTHER, "ch-other");
        resetToken(MEMBER, TOKEN_HASH);
        resetToken(OTHER, "o".repeat(64));
    }

    private boolean sessionsGone() {
        return sessions.verify(FIRST, MEMBER) == LoginSessionStatus.NOT_FOUND
                && sessions.verify(SECOND, MEMBER) == LoginSessionStatus.NOT_FOUND
                && !redisTemplate.hasKey("auth:refresh:" + "a".repeat(64))
                && !redisTemplate.hasKey("auth:refresh:" + "b".repeat(64))
                && !redisTemplate.hasKey(INDEX);
    }

    private boolean sessionsKept() {
        return sessions.verify(FIRST, MEMBER) == LoginSessionStatus.ACTIVE
                && sessions.verify(SECOND, MEMBER) == LoginSessionStatus.ACTIVE;
    }

    private boolean challengeGone() {
        return !redisTemplate.hasKey("auth:otp:challenge:ch-1") && !redisTemplate.hasKey("auth:otp:member:42:current");
    }

    private boolean resetGone() {
        return !redisTemplate.hasKey("auth:pwreset:" + TOKEN_HASH)
                && !redisTemplate.hasKey("auth:pwreset:member:42:current");
    }

    private void assertOtherMemberUntouched() {
        assertThat(sessions.verify(FOREIGN, OTHER)).isEqualTo(LoginSessionStatus.ACTIVE);
        assertThat(redisTemplate.hasKey("auth:otp:challenge:ch-other")).isTrue();
        assertThat(redisTemplate.hasKey("auth:otp:member:7:current")).isTrue();
        assertThat(redisTemplate.hasKey("auth:pwreset:" + "o".repeat(64))).isTrue();
        assertThat(redisTemplate.hasKey("auth:pwreset:member:7:current")).isTrue();
    }

    @Test
    void disableAfterACompletedRotationRevokesTheRotatedRefreshToo() { // MB-T146(RF-F22): 회전 먼저
        session(FIRST, MEMBER, 'a');
        String oldHash = "a".repeat(64);
        String newHash = "n".repeat(64);
        RefreshTokenRecord looked = sessions.findRefresh(oldHash).orElseThrow();
        assertThat(sessions.rotate(new RefreshRotation(FIRST, MEMBER, oldHash, newHash, looked.expiresAt())))
                .isEqualTo(RotateResult.ROTATED);

        revoker.revoke(MEMBER, Scope.DISABLE);

        assertThat(sessions.verify(FIRST, MEMBER)).isEqualTo(LoginSessionStatus.NOT_FOUND); // 새로 받은 Access도 거부
        assertThat(redisTemplate.hasKey("auth:refresh:" + newHash)).isFalse();
        assertThat(sessions.findRefresh(newHash)).isEmpty();
        assertThat(sessions.findRefresh(oldHash)).isEmpty(); // USED 기록이 남아도 세션이 없어 쓸 수 없다
        assertThat(redisTemplate.hasKey(INDEX)).isFalse();
    }

    @Test
    void disableBetweenLookupAndRotationLeavesNothingToRotate() { // MB-T146(RF-F22): 조회 뒤 정지 먼저
        session(FIRST, MEMBER, 'a');
        String oldHash = "a".repeat(64);
        String newHash = "n".repeat(64);
        RefreshTokenRecord looked = sessions.findRefresh(oldHash).orElseThrow();

        revoker.revoke(MEMBER, Scope.DISABLE);
        RotateResult result = sessions.rotate(new RefreshRotation(looked.sessionId(), looked.memberId(), oldHash,
                newHash, looked.expiresAt()));

        assertThat(result).isEqualTo(RotateResult.INVALID);
        assertThat(sessions.verify(FIRST, MEMBER)).isEqualTo(LoginSessionStatus.NOT_FOUND); // 세션을 되살리지 않는다
        assertThat(redisTemplate.hasKey("auth:refresh:" + newHash)).isFalse();
        assertThat(redisTemplate.keys("auth:session:*")).isEmpty();
    }

    @Test
    void disableRevokesSessionsChallengeAndResetToken() { // MB-T086
        everything();

        revoker.revoke(MEMBER, Scope.DISABLE);

        assertThat(sessionsGone()).isTrue();
        assertThat(challengeGone()).isTrue();
        assertThat(resetGone()).isTrue();
        assertOtherMemberUntouched();
    }

    @Test
    void enableRemovesChallengeAndResetTokenOnly() { // MB-T087: 세션 복구 없음, 해제 시점 증거만 지움
        everything();

        revoker.revoke(MEMBER, Scope.ENABLE);

        assertThat(sessionsKept()).isTrue();
        assertThat(challengeGone()).isTrue();
        assertThat(resetGone()).isTrue();
        assertOtherMemberUntouched();
    }

    @Test
    void roleChangeRevokesSessionsOnly() { // MB-T088
        everything();

        revoker.revoke(MEMBER, Scope.ROLE);

        assertThat(sessionsGone()).isTrue();
        assertThat(redisTemplate.hasKey("auth:otp:challenge:ch-1")).isTrue();
        assertThat(redisTemplate.hasKey("auth:pwreset:" + TOKEN_HASH)).isTrue();
        assertOtherMemberUntouched();
    }

    @Test
    void logoutAllRevokesSessionsAndChallengeButKeepsResetToken() { // MB-T096
        everything();

        revoker.revoke(MEMBER, Scope.LOGOUT_ALL);

        assertThat(sessionsGone()).isTrue();
        assertThat(challengeGone()).isTrue();
        assertThat(redisTemplate.hasKey("auth:pwreset:" + TOKEN_HASH)).isTrue();
        assertThat(redisTemplate.hasKey("auth:pwreset:member:42:current")).isTrue();
        assertOtherMemberUntouched();
    }

    private static final String WITHDRAWAL_OTP = "auth:wotp:member:42";

    private void withdrawalOtp(long memberId) {
        redisTemplate.opsForHash().put("auth:wotp:member:" + memberId, "sid", FIRST);
    }

    @Test
    void withdrawRevokesSessionsChallengeResetTokenAndWithdrawalOtp() { // MB-T114, MB-D045 ④
        everything();
        withdrawalOtp(MEMBER);
        withdrawalOtp(OTHER);

        revoker.revoke(MEMBER, Scope.WITHDRAW);

        assertThat(sessionsGone()).isTrue();
        assertThat(challengeGone()).isTrue();
        assertThat(resetGone()).isTrue();
        assertThat(redisTemplate.hasKey(WITHDRAWAL_OTP)).isFalse();
        assertThat(redisTemplate.hasKey("auth:wotp:member:7")).isTrue();
        assertOtherMemberUntouched();
    }

    @Test
    void disableAndLogoutAllAlsoRemoveTheWithdrawalOtp() { // MB-T114, MB-D046 ②
        withdrawalOtp(MEMBER);
        revoker.revoke(MEMBER, Scope.DISABLE);
        assertThat(redisTemplate.hasKey(WITHDRAWAL_OTP)).isFalse();

        withdrawalOtp(MEMBER);
        revoker.revoke(MEMBER, Scope.LOGOUT_ALL);
        assertThat(redisTemplate.hasKey(WITHDRAWAL_OTP)).isFalse();
    }

    @Test
    void enableAndRoleChangeKeepTheWithdrawalOtp() { // MB-T114: 결정 범위 밖(해제·역할 변경)은 건드리지 않는다
        withdrawalOtp(MEMBER);
        revoker.revoke(MEMBER, Scope.ENABLE);
        revoker.revoke(MEMBER, Scope.ROLE);

        assertThat(redisTemplate.hasKey(WITHDRAWAL_OTP)).isTrue();
    }

    @Test
    void wrongTypeWithdrawalOtpKeyIsUnavailableAndNothingIsWritten() { // MB-D035 ⑤: 쓰기 전 자료형 확인
        session(FIRST, MEMBER, 'a');
        redisTemplate.opsForValue().set(WITHDRAWAL_OTP, "not-a-hash");

        assertThatThrownBy(() -> revoker.revoke(MEMBER, Scope.WITHDRAW))
                .isInstanceOf(LoginSessionStoreUnavailableException.class);

        assertThat(sessions.verify(FIRST, MEMBER)).isEqualTo(LoginSessionStatus.ACTIVE);
    }

    @Test
    void foreignOrStaleSidsInTheIndexAreOnlyRemovedFromTheIndex() { // 다른 회원 세션 보존
        session(FIRST, MEMBER, 'a');
        session(FOREIGN, OTHER, 'f');
        redisTemplate.opsForSet().add(INDEX, FOREIGN, "gone-sid");

        revoker.revoke(MEMBER, Scope.ROLE);

        assertThat(sessions.verify(FOREIGN, OTHER)).isEqualTo(LoginSessionStatus.ACTIVE);
        assertThat(redisTemplate.hasKey("auth:refresh:" + "f".repeat(64))).isTrue();
        assertThat(redisTemplate.hasKey(INDEX)).isFalse();
    }

    @Test
    void pointersToAnotherMembersChallengeOrTokenDoNotDeleteThem() { // 다른 회원 Challenge·토큰 보존
        otpChallenge(OTHER, "ch-other");
        resetToken(OTHER, "o".repeat(64));
        redisTemplate.opsForValue().set("auth:otp:member:42:current", "ch-other");
        redisTemplate.opsForValue().set("auth:pwreset:member:42:current", "o".repeat(64));

        revoker.revoke(MEMBER, Scope.DISABLE);

        assertThat(redisTemplate.hasKey("auth:otp:challenge:ch-other")).isTrue();
        assertThat(redisTemplate.hasKey("auth:pwreset:" + "o".repeat(64))).isTrue();
        assertThat(redisTemplate.hasKey("auth:otp:member:42:current")).isFalse();
        assertThat(redisTemplate.hasKey("auth:pwreset:member:42:current")).isFalse();
    }

    @Test
    void usedRefreshRecordsAreLeftToExpire() { // 기존 USED Refresh 정책 유지: 현재 Refresh 키만 지운다
        session(FIRST, MEMBER, 'a');
        redisTemplate.opsForHash().put("auth:refresh:" + "u".repeat(64), "sid", FIRST);
        redisTemplate.opsForHash().put("auth:refresh:" + "u".repeat(64), "memberId", "42");

        revoker.revoke(MEMBER, Scope.LOGOUT_ALL);

        assertThat(sessions.verify(FIRST, MEMBER)).isEqualTo(LoginSessionStatus.NOT_FOUND);
        assertThat(redisTemplate.hasKey("auth:refresh:" + "u".repeat(64))).isTrue();
        assertThat(sessions.findRefresh("u".repeat(64))).isEmpty();
    }

    @Test
    void wrongTypeKeysAreUnavailableAndNothingIsWritten() { // MB-D035 ⑤: 쓰기 전 자료형 확인
        session(FIRST, MEMBER, 'a');
        otpChallenge(MEMBER, "ch-1");
        redisTemplate.opsForHash().put("auth:pwreset:member:42:current", "x", "y"); // 문자열이어야 할 포인터가 HASH

        assertThatThrownBy(() -> revoker.revoke(MEMBER, Scope.DISABLE))
                .isInstanceOf(LoginSessionStoreUnavailableException.class);

        assertThat(sessions.verify(FIRST, MEMBER)).isEqualTo(LoginSessionStatus.ACTIVE);
        assertThat(redisTemplate.hasKey("auth:otp:challenge:ch-1")).isTrue();
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ClockConfig {
        @Bean
        Clock clock() {
            return Clock.systemUTC();
        }
    }
}
