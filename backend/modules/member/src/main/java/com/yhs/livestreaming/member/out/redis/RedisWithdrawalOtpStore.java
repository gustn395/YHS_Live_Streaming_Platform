package com.yhs.livestreaming.member.out.redis;

import com.yhs.livestreaming.global.auth.LoginSessionStoreUnavailableException;
import com.yhs.livestreaming.member.app.limit.MemberLimitProperties;
import com.yhs.livestreaming.member.app.limit.MemberLimitProperties.OtpIssue;
import com.yhs.livestreaming.member.app.withdrawal.WithdrawalOtpStore;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/**
 * Redis 탈퇴 OTP 저장소(MB-D046). 키는 회원당 하나({@code auth:wotp:member:{id}}, HASH)이고 발급 제한·24시간 실패 카운터는
 * 로그인 OTP 키({@code auth:otp:member:{id}:*})를 같이 쓴다. 발급·검증·발송 결과 반영은 각각 Lua 하나로 원자 처리한다.
 * OTP 원문은 저장하지 않는다(HMAC만).
 */
@Component
public class RedisWithdrawalOtpStore implements WithdrawalOtpStore {

    @SuppressWarnings("rawtypes")
    private static final DefaultRedisScript<List> ISSUE = RedisLuaScripts.load("withdrawal_otp_issue", List.class);
    @SuppressWarnings("rawtypes")
    private static final DefaultRedisScript<List> VERIFY = RedisLuaScripts.load("withdrawal_otp_verify", List.class);
    private static final DefaultRedisScript<Long> SETTLE = RedisLuaScripts.load("withdrawal_otp_settle", Long.class);
    private static final String HOUR = Long.toString(Duration.ofHours(1).toMillis());
    private static final String DAY = Long.toString(Duration.ofHours(24).toMillis());

    private final StringRedisTemplate redis;
    private final OtpIssue limits;

    public RedisWithdrawalOtpStore(StringRedisTemplate redis, MemberLimitProperties limits) {
        this.redis = redis;
        this.limits = limits.otpIssue();
    }

    @Override
    public IssueResult issue(NewWithdrawalOtp otp, Instant now) {
        long member = otp.memberId();
        List<?> result = run(() -> redis.execute(ISSUE,
                List.of(RedisKeys.withdrawalOtp(member), RedisKeys.otpMember(member, "last-issued"),
                        RedisKeys.otpMember(member, "issue:1h"), RedisKeys.otpMember(member, "issue:24h"),
                        RedisKeys.otpMember(member, "fail:24h")),
                otp.issueId(), Long.toString(member), otp.sid(), otp.otpHmac(), otp.keyId(),
                Long.toString(otp.otpExpiresAt().toEpochMilli()), Long.toString(limits.interval().toMillis()),
                Integer.toString(limits.hourlyMax()), Integer.toString(limits.dailyMax()),
                Integer.toString(limits.dailyFailureMax()), HOUR, DAY));
        long code = number(result, 0);
        long value = number(result, 1);
        return switch ((int) code) {
            case 1 -> new IssueResult(true, Duration.ZERO);
            case -1, -2, -3 -> new IssueResult(false, Duration.ofMillis(value));
            default -> throw new LoginSessionStoreUnavailableException("탈퇴 OTP 발급 결과를 해석할 수 없다", null);
        };
    }

    @Override
    public Optional<String> currentIssueId(long memberId) {
        Object value = run(() -> redis.opsForHash().get(RedisKeys.withdrawalOtp(memberId), "issueId"));
        return Optional.ofNullable(value).map(Object::toString);
    }

    @Override
    public void confirmDelivered(long memberId, String issueId) {
        settle(memberId, issueId, "CONFIRM");
    }

    @Override
    public void cancel(long memberId, String issueId) {
        settle(memberId, issueId, "CANCEL");
    }

    @Override
    public VerifyResult verify(long memberId, String issueId, String sid, String inputHmac, Instant now) {
        List<?> result = run(() -> redis.execute(VERIFY,
                List.of(RedisKeys.withdrawalOtp(memberId), RedisKeys.otpMember(memberId, "fail:24h")),
                issueId, sid, inputHmac, Long.toString(now.toEpochMilli()),
                Integer.toString(limits.attemptsPerOtp()), Integer.toString(limits.dailyFailureMax()), DAY));
        long code = number(result, 0);
        long value = number(result, 1);
        return switch ((int) code) {
            case 1 -> new VerifyResult(VerifyStatus.MATCH, Duration.ZERO);
            case 0, -5 -> new VerifyResult(VerifyStatus.INVALID, Duration.ZERO);
            case -6 -> new VerifyResult(VerifyStatus.MISMATCH, Duration.ZERO);
            case -3 -> new VerifyResult(VerifyStatus.RATE_LIMITED, Duration.ofMillis(value));
            default -> throw new LoginSessionStoreUnavailableException("탈퇴 OTP 검증 결과를 해석할 수 없다", null);
        };
    }

    private void settle(long memberId, String issueId, String mode) {
        Long result = run(() -> redis.execute(SETTLE, List.of(RedisKeys.withdrawalOtp(memberId)), issueId, mode));
        if (result == null) {
            throw new LoginSessionStoreUnavailableException("탈퇴 OTP 저장소 결과를 확인할 수 없다", null);
        }
    }

    private static long number(List<?> result, int index) {
        if (result == null || result.size() <= index || !(result.get(index) instanceof Number number)) {
            throw new LoginSessionStoreUnavailableException("탈퇴 OTP 저장소 결과를 확인할 수 없다", null);
        }
        return number.longValue();
    }

    private static <T> T run(Supplier<T> command) {
        try {
            return command.get();
        } catch (DataAccessException ex) {
            throw new LoginSessionStoreUnavailableException("탈퇴 OTP 저장소를 사용할 수 없다", ex);
        }
    }
}
