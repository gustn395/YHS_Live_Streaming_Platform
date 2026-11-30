package com.yhs.livestreaming.member.out.redis;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.member.app.limit.MemberLimitProperties;
import com.yhs.livestreaming.member.app.otp.NewOtpChallenge;
import com.yhs.livestreaming.member.app.withdrawal.WithdrawalOtpStore.IssueResult;
import com.yhs.livestreaming.member.app.withdrawal.WithdrawalOtpStore.NewWithdrawalOtp;
import com.yhs.livestreaming.member.app.withdrawal.WithdrawalOtpStore.VerifyStatus;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.data.redis.test.autoconfigure.DataRedisTest;

/**
 * MB-T115(실제 Redis): 탈퇴 OTP(MB-D046). 회원당 하나, sid 묶음, 발송 확인 전 검증 불가, 실제 불일치만 실패로 셈,
 * 로그인 OTP와 발급 제한·24시간 실패 합산.
 */
@DataRedisTest
class RedisWithdrawalOtpStoreTest extends RedisTestSupport {

    private static final long MEMBER = 42L;
    private static final String SID = "S".repeat(43);
    private static final String OTHER_SID = "O".repeat(43);
    private static final String KEY = "auth:wotp:member:42";
    private static final String FAIL_24H = "auth:otp:member:42:fail:24h";
    private static final String LAST_ISSUED = "auth:otp:member:42:last-issued";

    private RedisWithdrawalOtpStore store;
    private Instant now;

    @BeforeEach
    void setUp() {
        store = new RedisWithdrawalOtpStore(redisTemplate, MemberLimitProperties.defaults());
        now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
    }

    private IssueResult issue(String issueId, String hmac) {
        return store.issue(new NewWithdrawalOtp(MEMBER, issueId, SID, hmac, "k1", now.plus(Duration.ofMinutes(5))),
                now);
    }

    private void issueConfirmed(String issueId, String hmac) {
        assertThat(issue(issueId, hmac).issued()).isTrue();
        store.confirmDelivered(MEMBER, issueId);
    }

    @Test
    void confirmedOtpMatchesOnceAndIsConsumed() { // MB-T115
        issueConfirmed("i1", "good");

        assertThat(store.currentIssueId(MEMBER)).contains("i1");
        assertThat(store.verify(MEMBER, "i1", SID, "good", now).status()).isEqualTo(VerifyStatus.MATCH);
        assertThat(redisTemplate.hasKey(KEY)).isFalse();
        assertThat(store.verify(MEMBER, "i1", SID, "good", now).status()).isEqualTo(VerifyStatus.INVALID);
    }

    @Test
    void unconfirmedOtpCannotBeVerified() { // MB-T115: 메일 발송 확인 전
        assertThat(issue("i1", "good").issued()).isTrue();

        assertThat(store.verify(MEMBER, "i1", SID, "good", now).status()).isEqualTo(VerifyStatus.INVALID);
        assertThat(redisTemplate.hasKey(FAIL_24H)).isFalse();
    }

    @Test
    void anotherSessionOrIssueIsInvalidAndNotCountedAsFailure() { // MB-T115, MB-D046 ③ 사용자 조건
        issueConfirmed("i1", "good");

        assertThat(store.verify(MEMBER, "i1", OTHER_SID, "good", now).status()).isEqualTo(VerifyStatus.INVALID);
        assertThat(store.verify(MEMBER, "old", SID, "good", now).status()).isEqualTo(VerifyStatus.INVALID);
        assertThat(redisTemplate.hasKey(FAIL_24H)).isFalse();
        assertThat(redisTemplate.opsForHash().get(KEY, "attempts")).isEqualTo("0");
        assertThat(store.verify(MEMBER, "i1", SID, "good", now).status()).isEqualTo(VerifyStatus.MATCH);
    }

    @Test
    void mismatchCountsAndTheFifthMismatchInvalidatesTheOtp() { // MB-T115: OTP당 5회
        issueConfirmed("i1", "good");

        for (int i = 1; i <= 5; i++) {
            assertThat(store.verify(MEMBER, "i1", SID, "bad", now).status()).isEqualTo(VerifyStatus.MISMATCH);
        }

        assertThat(redisTemplate.opsForValue().get(FAIL_24H)).isEqualTo("5");
        assertThat(store.verify(MEMBER, "i1", SID, "good", now).status()).isEqualTo(VerifyStatus.INVALID);
    }

    @Test
    void expiredOtpIsInvalidAndNotCounted() { // MB-T115
        issueConfirmed("i1", "good");

        assertThat(store.verify(MEMBER, "i1", SID, "bad", now.plus(Duration.ofMinutes(6))).status())
                .isEqualTo(VerifyStatus.INVALID);
        assertThat(redisTemplate.hasKey(FAIL_24H)).isFalse();
    }

    @Test
    void aNewIssueReplacesThePreviousOtp() { // MB-T115: 회원당 하나
        issueConfirmed("i1", "first");
        redisTemplate.delete(LAST_ISSUED); // 60초 간격이 지난 것으로 둔다

        issueConfirmed("i2", "second");

        assertThat(store.currentIssueId(MEMBER)).contains("i2");
        assertThat(store.verify(MEMBER, "i1", SID, "first", now).status()).isEqualTo(VerifyStatus.INVALID);
        assertThat(store.verify(MEMBER, "i2", SID, "second", now).status()).isEqualTo(VerifyStatus.MATCH);
    }

    @Test
    void issuingSharesTheIntervalAndCountsWithLoginOtp() { // MB-T115, MB-D046 ③: 로그인 OTP와 합산
        RedisOtpChallengeStore login = new RedisOtpChallengeStore(redisTemplate, MemberLimitProperties.defaults(),
                java.time.Clock.systemUTC());
        login.issueForLogin(new NewOtpChallenge("c".repeat(43), MEMBER, "h", "d", "k1", now.plus(Duration.ofMinutes(5)),
                now.plus(Duration.ofMinutes(10)), "m@example.com", ""), now);

        IssueResult blocked = issue("i1", "good");

        assertThat(blocked.issued()).isFalse();
        assertThat(blocked.retryAfter()).isPositive();
        redisTemplate.delete(LAST_ISSUED);
        assertThat(issue("i1", "good").issued()).isTrue();
        assertThat(redisTemplate.opsForValue().get("auth:otp:member:42:issue:1h")).isEqualTo("2");
    }

    @Test
    void theDailyFailureLimitBlocksIssueAndVerify() { // MB-T115: 24시간 실패 10회(로그인과 합산)
        issueConfirmed("i1", "good");
        redisTemplate.opsForValue().set(FAIL_24H, "10", Duration.ofHours(1));

        assertThat(store.verify(MEMBER, "i1", SID, "good", now).status()).isEqualTo(VerifyStatus.RATE_LIMITED);
        redisTemplate.delete(LAST_ISSUED);
        assertThat(issue("i2", "good").issued()).isFalse();
    }

    @Test
    void cancelRemovesOnlyThatIssue() { // MB-T115: 메일 발송 실패 보상
        assertThat(issue("i1", "good").issued()).isTrue();

        store.cancel(MEMBER, "other");
        assertThat(redisTemplate.hasKey(KEY)).isTrue();
        store.cancel(MEMBER, "i1");
        assertThat(redisTemplate.hasKey(KEY)).isFalse();
        assertThat(redisTemplate.hasKey(LAST_ISSUED)).isTrue(); // 간격은 되돌리지 않는다
    }

    @Test
    void theOtpExpiresWithItsValidity() { // MB-T115: 5분 뒤 키가 사라진다
        issueConfirmed("i1", "good");

        Long ttl = redisTemplate.getExpire(KEY);
        assertThat(ttl).isBetween(280L, 300L);
    }
}
