package com.yhs.livestreaming.member.app.withdrawal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.global.auth.AuthenticatedMember;
import com.yhs.livestreaming.global.auth.LoginSessionStoreUnavailableException;
import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import com.yhs.livestreaming.global.error.ErrorCode;
import com.yhs.livestreaming.global.error.TooManyRequestsException;
import com.yhs.livestreaming.member.app.MemberErrorCode;
import com.yhs.livestreaming.member.app.otp.MemberOtpProperties;
import com.yhs.livestreaming.member.app.otp.OtpCodes;
import com.yhs.livestreaming.member.app.session.MemberAuthStateRevoker.Scope;
import com.yhs.livestreaming.member.domain.AccountStatus;
import com.yhs.livestreaming.member.domain.MemberRole;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.dao.PessimisticLockingFailureException;

/**
 * MB-T117~MB-T120: 회원 탈퇴 서비스(MB-D045 ①②④⑤)와 탈퇴 OTP(MB-D046). 저장소·Redis는 대역이다(실제 PostgreSQL·Redis는
 * 영속성·Redis 테스트와 app 통합 테스트).
 */
class WithdrawalServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-30T00:00:00Z");
    private static final String OTP_KEY = "Zm9vYmFyZm9vYmFyZm9vYmFyZm9vYmFyZm9vYmFyMTI=";
    private static final String SID = "S".repeat(43);

    private final WithdrawalFakes.Members members = new WithdrawalFakes.Members();
    private final WithdrawalFakes.Sessions sessions = new WithdrawalFakes.Sessions();
    private final WithdrawalFakes.Withdrawals withdrawals = new WithdrawalFakes.Withdrawals(members);
    private final WithdrawalFakes.Otps otps = new WithdrawalFakes.Otps();
    private final WithdrawalFakes.Mail mail = new WithdrawalFakes.Mail();
    private final WithdrawalFakes.Attempts attempts = new WithdrawalFakes.Attempts();
    private final WithdrawalFakes.Revoker revoker = new WithdrawalFakes.Revoker(withdrawals);
    private final WithdrawalService service = new WithdrawalService(members, sessions, withdrawals, otps,
            new OtpCodes(new MemberOtpProperties(OTP_KEY, "k1")), mail, new WithdrawalFakes.Hasher(), attempts, revoker,
            Duration.ofSeconds(3), Clock.fixed(NOW, ZoneOffset.UTC));

    private static AuthenticatedMember me(long id) {
        return new AuthenticatedMember(id, "USER", SID);
    }

    private static ErrorCode code(Runnable action) {
        try {
            action.run();
        } catch (BusinessException ex) {
            return ex.errorCode();
        }
        throw new AssertionError("예외가 나지 않았다");
    }

    // ----- LOCAL -----

    @Test
    void localMemberWithdrawsWithTheCurrentPassword() { // MB-T117, MB-D045 ②④
        members.add(WithdrawalFakes.local(1L, "pw:secret", AccountStatus.ACTIVE, MemberRole.USER));

        service.withdraw(me(1L), 1L, "secret", null);

        assertThat(withdrawals.log).containsExactly("lock:1", "anonymize:1", "revoke:1:WITHDRAW@locked");
        assertThat(members.status(1L)).isEqualTo(AccountStatus.WITHDRAWN);
    }

    @Test
    void wrongPasswordIsBadRequestCountsAndKeepsEverything() { // MB-T117, MB-D045 ②: 비밀번호 변경 카운터와 합산
        members.add(WithdrawalFakes.local(1L, "pw:secret", AccountStatus.ACTIVE, MemberRole.USER));

        assertThat(code(() -> service.withdraw(me(1L), 1L, "wrong", null)))
                .isEqualTo(MemberErrorCode.CURRENT_PASSWORD_MISMATCH);
        assertThat(attempts.failures).isEqualTo(1);
        assertThat(withdrawals.log).isEmpty();
        assertThat(sessions.revoked).isEmpty();
    }

    @Test
    void blockedPasswordChecksAreTooManyRequestsWithoutVerifying() { // MB-T117: 차단 중 검증하지 않음
        members.add(WithdrawalFakes.local(1L, "pw:secret", AccountStatus.ACTIVE, MemberRole.USER));
        attempts.blocked = Duration.ofMinutes(10);

        assertThatThrownBy(() -> service.withdraw(me(1L), 1L, "secret", null))
                .isInstanceOfSatisfying(TooManyRequestsException.class, ex -> {
                    assertThat(ex.errorCode()).isEqualTo(MemberErrorCode.PASSWORD_CHANGE_TEMPORARILY_BLOCKED);
                    assertThat(ex.retryAfter()).isEqualTo(Duration.ofMinutes(10));
                });
        assertThat(withdrawals.log).isEmpty();
    }

    @Test
    void theTenthWrongPasswordBlocks() { // MB-T117
        members.add(WithdrawalFakes.local(1L, "pw:secret", AccountStatus.ACTIVE, MemberRole.USER));
        attempts.failures = 9;

        assertThat(code(() -> service.withdraw(me(1L), 1L, "wrong", null)))
                .isEqualTo(MemberErrorCode.PASSWORD_CHANGE_TEMPORARILY_BLOCKED);
    }

    @Test
    void passwordChangedBeforeTheLockIsAConflictAndNothingChanges() { // MB-T117: 잠근 행의 해시를 다시 비교한다
        members.add(WithdrawalFakes.local(1L, "pw:secret", AccountStatus.ACTIVE, MemberRole.USER));
        withdrawals.onLock = () -> members.setPasswordHash(1L, "pw:changed");

        assertThat(code(() -> service.withdraw(me(1L), 1L, "secret", null)))
                .isEqualTo(MemberErrorCode.PASSWORD_CHANGE_CONFLICT);
        assertThat(withdrawals.log).containsExactly("lock:1");
    }

    @Test
    void wrongMethodIsBadRequest() { // MB-T117, MB-D045 ②
        members.add(WithdrawalFakes.local(1L, "pw:secret", AccountStatus.ACTIVE, MemberRole.USER));
        members.add(WithdrawalFakes.google(2L, AccountStatus.ACTIVE));

        assertThat(code(() -> service.withdraw(me(1L), 1L, null, "1234"))).isEqualTo(MemberErrorCode.WITHDRAWAL_METHOD_MISMATCH);
        assertThat(code(() -> service.withdraw(me(2L), 2L, "secret", null)))
                .isEqualTo(MemberErrorCode.WITHDRAWAL_METHOD_MISMATCH);
        assertThat(code(() -> service.issueOtp(me(1L), 1L))).isEqualTo(MemberErrorCode.WITHDRAWAL_METHOD_MISMATCH);
        assertThat(withdrawals.log).isEmpty();
    }

    // ----- 상태·마지막 ADMIN -----

    @Test
    void disabledMissingPendingOrWithdrawnMemberLosesTheSession() { // MB-T118, MB-D028 규칙
        members.add(WithdrawalFakes.local(1L, "pw:secret", AccountStatus.DISABLED, MemberRole.USER));
        assertThat(code(() -> service.withdraw(me(1L), 1L, "secret", null))).isEqualTo(MemberErrorCode.ACCOUNT_DISABLED);
        members.add(WithdrawalFakes.local(2L, "pw:secret", AccountStatus.PENDING, MemberRole.USER));
        assertThat(code(() -> service.withdraw(me(2L), 2L, "secret", null))).isEqualTo(CommonErrorCode.UNAUTHENTICATED);
        members.add(WithdrawalFakes.local(3L, "pw:secret", AccountStatus.WITHDRAWN, MemberRole.USER));
        assertThat(code(() -> service.issueOtp(me(3L), 3L))).isEqualTo(CommonErrorCode.UNAUTHENTICATED);
        assertThat(code(() -> service.withdraw(me(99L), 99L, "secret", null))).isEqualTo(CommonErrorCode.UNAUTHENTICATED);

        assertThat(sessions.revoked).containsExactly(SID + ":1", SID + ":2", SID + ":3", SID + ":99");
        assertThat(withdrawals.log).isEmpty();
    }

    @Test
    void lastActiveAdminCannotWithdraw() { // MB-T118, MB-D045 ①
        members.add(WithdrawalFakes.local(1L, "pw:secret", AccountStatus.ACTIVE, MemberRole.ADMIN));

        assertThat(code(() -> service.withdraw(me(1L), 1L, "secret", null))).isEqualTo(MemberErrorCode.LAST_ADMIN_PROTECTED);
        assertThat(withdrawals.log).containsExactly("lock:1");

        members.add(WithdrawalFakes.local(2L, "pw:secret", AccountStatus.ACTIVE, MemberRole.ADMIN));
        service.withdraw(me(1L), 1L, "secret", null);
        assertThat(members.status(1L)).isEqualTo(AccountStatus.WITHDRAWN);
    }

    @Test
    void stateChangedBeforeTheLockFollowsTheLockedRow() { // MB-T118: 잠근 뒤 다시 읽은 값만 믿는다
        members.add(WithdrawalFakes.local(1L, "pw:secret", AccountStatus.ACTIVE, MemberRole.USER));
        withdrawals.onLock = () -> members.setStatus(1L, AccountStatus.DISABLED);

        assertThat(code(() -> service.withdraw(me(1L), 1L, "secret", null))).isEqualTo(MemberErrorCode.ACCOUNT_DISABLED);
        assertThat(withdrawals.log).containsExactly("lock:1");
    }

    // ----- 오류 시점(MB-D045 ④) -----

    @Test
    void lockTimeoutOrDeadlockBeforeRedisIsAConflict() { // MB-T118
        members.add(WithdrawalFakes.local(1L, "pw:secret", AccountStatus.ACTIVE, MemberRole.USER));
        withdrawals.lockFailure = new PessimisticLockingFailureException("55P03");

        assertThat(code(() -> service.withdraw(me(1L), 1L, "secret", null))).isEqualTo(MemberErrorCode.ADMIN_CHANGE_CONFLICT);
    }

    @Test
    void redisFailureRollsBackAsServiceUnavailable() { // MB-T118: Lua 실패면 롤백(503)
        members.add(WithdrawalFakes.local(1L, "pw:secret", AccountStatus.ACTIVE, MemberRole.USER));
        revoker.failure = new LoginSessionStoreUnavailableException("down", null);

        assertThatThrownBy(() -> service.withdraw(me(1L), 1L, "secret", null))
                .isInstanceOf(LoginSessionStoreUnavailableException.class);
        assertThat(withdrawals.rolledBack).isTrue();
        assertThat(members.status(1L)).isEqualTo(AccountStatus.ACTIVE);
    }

    @Test
    void lockingFailureAfterRedisIsNotReportedAsAConflict() { // MB-T118: Redis 뒤 DB 실패는 경합이 아니다(500)
        members.add(WithdrawalFakes.local(1L, "pw:secret", AccountStatus.ACTIVE, MemberRole.USER));
        withdrawals.commitFailure = new PessimisticLockingFailureException("after redis");

        assertThatThrownBy(() -> service.withdraw(me(1L), 1L, "secret", null))
                .isInstanceOf(PessimisticLockingFailureException.class);
    }

    // ----- GOOGLE과 탈퇴 OTP(MB-D046) -----

    @Test
    void googleMemberReceivesAnOtpBoundToThisSessionAndWithdrawsWithIt() { // MB-T119
        members.add(WithdrawalFakes.google(2L, AccountStatus.ACTIVE));

        Instant expiresAt = service.issueOtp(me(2L), 2L);

        assertThat(expiresAt).isEqualTo(NOW.plus(Duration.ofMinutes(5)));
        assertThat(mail.sent).singleElement().satisfies(m -> assertThat(m.email()).isEqualTo("g2@example.com"));
        assertThat(otps.lastIssued.sid()).isEqualTo(SID);
        assertThat(otps.confirmed).isTrue();

        service.withdraw(me(2L), 2L, null, mail.sent.get(0).code());

        assertThat(withdrawals.log).containsExactly("lock:2", "deleteLinks:2", "anonymize:2", "revoke:2:WITHDRAW@locked");
    }

    @Test
    void otpMismatchInvalidAndRateLimitMapToTheirCodes() { // MB-T119, MB-D046 ③
        members.add(WithdrawalFakes.google(2L, AccountStatus.ACTIVE));
        service.issueOtp(me(2L), 2L);
        String good = mail.sent.get(0).code();
        String bad = good.equals("0000") ? "1111" : "0000";

        assertThat(code(() -> service.withdraw(me(2L), 2L, null, bad))).isEqualTo(MemberErrorCode.WITHDRAWAL_OTP_MISMATCH);
        otps.nextVerify = WithdrawalOtpStore.VerifyStatus.INVALID;
        assertThat(code(() -> service.withdraw(me(2L), 2L, null, good))).isEqualTo(MemberErrorCode.WITHDRAWAL_OTP_INVALID);
        otps.nextVerify = WithdrawalOtpStore.VerifyStatus.RATE_LIMITED;
        assertThatThrownBy(() -> service.withdraw(me(2L), 2L, null, good))
                .isInstanceOfSatisfying(TooManyRequestsException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(MemberErrorCode.OTP_RATE_LIMITED));
        assertThat(withdrawals.log).isEmpty();
    }

    @Test
    void withoutAnIssuedOtpTheOtpIsInvalid() { // MB-T119
        members.add(WithdrawalFakes.google(2L, AccountStatus.ACTIVE));

        assertThat(code(() -> service.withdraw(me(2L), 2L, null, "1234"))).isEqualTo(MemberErrorCode.WITHDRAWAL_OTP_INVALID);
    }

    @Test
    void issueLimitIsTooManyRequestsWithRetryAfterAndNoMail() { // MB-T119: 로그인 OTP와 합산한 발급 제한
        members.add(WithdrawalFakes.google(2L, AccountStatus.ACTIVE));
        otps.limitedFor = Duration.ofSeconds(42);

        assertThatThrownBy(() -> service.issueOtp(me(2L), 2L))
                .isInstanceOfSatisfying(TooManyRequestsException.class, ex -> {
                    assertThat(ex.errorCode()).isEqualTo(MemberErrorCode.OTP_RATE_LIMITED);
                    assertThat(ex.retryAfter()).isEqualTo(Duration.ofSeconds(42));
                });
        assertThat(mail.sent).isEmpty();
    }

    @Test
    void mailFailureCancelsTheOtpAndIsServiceUnavailable() { // MB-T120, MB-D046 ④
        members.add(WithdrawalFakes.google(2L, AccountStatus.ACTIVE));
        mail.failure = new RuntimeException("smtp down");

        assertThat(code(() -> service.issueOtp(me(2L), 2L))).isEqualTo(MemberErrorCode.OTP_DELIVERY_UNAVAILABLE);
        assertThat(otps.cancelled).containsExactly(otps.lastIssued.issueId());
        assertThat(otps.confirmed).isFalse();
    }

    // ----- 예상 memberId 불일치(MB-D048 ③④): 업무상 부수 효과 전에 거부 -----

    @Test
    void mismatchedExpectedMemberIsRejectedBeforeTheWithdrawalDoesAnything() { // MB-T130
        members.add(WithdrawalFakes.local(1L, "pw:secret", AccountStatus.ACTIVE, MemberRole.USER));
        members.add(WithdrawalFakes.local(3L, "pw:other", AccountStatus.DISABLED, MemberRole.USER));

        assertThat(code(() -> service.withdraw(me(1L), 2L, "secret", null)))
                .isEqualTo(MemberErrorCode.EXPECTED_MEMBER_MISMATCH);
        assertThat(code(() -> service.withdraw(me(1L), 2L, "wrong", null)))
                .isEqualTo(MemberErrorCode.EXPECTED_MEMBER_MISMATCH);
        attempts.blocked = Duration.ofMinutes(10);
        assertThat(code(() -> service.withdraw(me(1L), 2L, "secret", null)))
                .isEqualTo(MemberErrorCode.EXPECTED_MEMBER_MISMATCH);
        // 상태 재확인(DISABLED면 세션 폐기)보다도 먼저다
        assertThat(code(() -> service.withdraw(me(3L), 1L, "other", null)))
                .isEqualTo(MemberErrorCode.EXPECTED_MEMBER_MISMATCH);

        assertThat(attempts.failures).isZero();
        assertThat(sessions.revoked).isEmpty();
        assertThat(withdrawals.log).isEmpty();
        assertThat(members.status(1L)).isEqualTo(AccountStatus.ACTIVE);
        assertThat(members.status(3L)).isEqualTo(AccountStatus.DISABLED);
    }

    @Test
    void mismatchedExpectedMemberLeavesTheWithdrawalOtpUnconsumed() { // MB-T130
        members.add(WithdrawalFakes.google(2L, AccountStatus.ACTIVE));
        service.issueOtp(me(2L), 2L);
        String code = mail.sent.get(mail.sent.size() - 1).code();

        assertThat(code(() -> service.withdraw(me(2L), 9L, null, code)))
                .isEqualTo(MemberErrorCode.EXPECTED_MEMBER_MISMATCH);
        assertThat(withdrawals.log).isEmpty();

        service.withdraw(me(2L), 2L, null, code);
        assertThat(members.status(2L)).isEqualTo(AccountStatus.WITHDRAWN);
    }

    @Test
    void mismatchedExpectedMemberIssuesNoWithdrawalOtp() { // MB-T131
        members.add(WithdrawalFakes.google(2L, AccountStatus.ACTIVE));
        members.add(WithdrawalFakes.local(1L, "pw:secret", AccountStatus.ACTIVE, MemberRole.USER));

        assertThat(code(() -> service.issueOtp(me(2L), 1L))).isEqualTo(MemberErrorCode.EXPECTED_MEMBER_MISMATCH);
        // 계정 유형 확인(LOCAL이면 400)보다도 먼저다
        assertThat(code(() -> service.issueOtp(me(1L), 2L))).isEqualTo(MemberErrorCode.EXPECTED_MEMBER_MISMATCH);

        assertThat(otps.lastIssued).isNull();
        assertThat(mail.sent).isEmpty();
        assertThat(sessions.revoked).isEmpty();
    }
}
