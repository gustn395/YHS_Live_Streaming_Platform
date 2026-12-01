package com.yhs.livestreaming.member.app.withdrawal;

import com.yhs.livestreaming.global.auth.AuthenticatedMember;
import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import com.yhs.livestreaming.global.error.TooManyRequestsException;
import com.yhs.livestreaming.member.app.ExpectedMemberCheck;
import com.yhs.livestreaming.member.app.MemberErrorCode;
import com.yhs.livestreaming.member.app.MemberRepository;
import com.yhs.livestreaming.member.app.credential.PasswordChangeAttemptLimiter;
import com.yhs.livestreaming.member.app.limit.LoginAttemptLimiter.FailureOutcome;
import com.yhs.livestreaming.member.app.otp.OtpCodes;
import com.yhs.livestreaming.member.app.password.PasswordHasher;
import com.yhs.livestreaming.member.app.session.LoginSessionStore;
import com.yhs.livestreaming.member.app.session.MemberAuthStateRevoker;
import com.yhs.livestreaming.member.app.session.MemberAuthStateRevoker.Scope;
import com.yhs.livestreaming.member.app.session.RandomTokens;
import com.yhs.livestreaming.member.app.withdrawal.WithdrawalOtpStore.IssueResult;
import com.yhs.livestreaming.member.app.withdrawal.WithdrawalOtpStore.NewWithdrawalOtp;
import com.yhs.livestreaming.member.app.withdrawal.WithdrawalOtpStore.VerifyResult;
import com.yhs.livestreaming.member.domain.AccountStatus;
import com.yhs.livestreaming.member.domain.AccountType;
import com.yhs.livestreaming.member.domain.Member;
import com.yhs.livestreaming.member.domain.MemberRole;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.PessimisticLockingFailureException;

/**
 * 회원 탈퇴(MB-D045)와 탈퇴 OTP(MB-D046).
 *
 * <ol>
 *     <li>회원 재확인(MB-D028 규칙): 없음·PENDING·WITHDRAWN이면 이 요청의 세션을 폐기하고 401, DISABLED면 폐기하고 403.</li>
 *     <li>본인 확인(트랜잭션 밖): LOCAL은 현재 비밀번호(비밀번호 변경 실패 카운터와 합산, 차단 중 검증 안 함), GOOGLE은 탈퇴
 *     OTP(이 세션에 묶임). 계정 유형과 방식이 다르면 400.</li>
 *     <li>잠금 트랜잭션: lock_timeout → advisory lock → 연결 행 → 회원 행(저장소) → 잠근 행으로 상태·(LOCAL) 해시·마지막 ACTIVE
 *     ADMIN 재확인 → GOOGLE 연결 행 삭제 → 익명화 → 행 잠금을 쥔 채 Redis 정리 Lua → 커밋.</li>
 * </ol>
 * 오류 시점: Redis 호출 전의 잠금 대기 초과·교착은 409, Redis 실패·결과 미확인은 롤백 뒤 503(예외 그대로), Redis 호출 뒤의 DB
 * 실패·커밋 결과 미확인은 500(예외 그대로, 이미 폐기된 세션은 되돌리지 않음). 탈퇴 OTP는 검증 일치 때 소비되므로 그 뒤 DB 실패면
 * 새로 받아야 한다. 쿠키 삭제·CSRF 재생성은 컨트롤러가 한다.
 */
public class WithdrawalService {

    static final Duration OTP_TTL = Duration.ofMinutes(5); // 로그인 OTP와 같다(MB-D015)
    static final String AUTHENTICATION_REQUIRED = "인증이 필요합니다.";
    private static final String HMAC_PREFIX = "withdrawal:";

    private static final Logger log = LoggerFactory.getLogger(WithdrawalService.class);

    private final MemberRepository members;
    private final LoginSessionStore sessions;
    private final WithdrawalRepository withdrawals;
    private final WithdrawalOtpStore otps;
    private final OtpCodes codes;
    private final WithdrawalOtpMailSender mail;
    private final PasswordHasher hasher;
    private final PasswordChangeAttemptLimiter attempts;
    private final MemberAuthStateRevoker revoker;
    private final Duration lockTimeout;
    private final Clock clock;

    public WithdrawalService(MemberRepository members, LoginSessionStore sessions, WithdrawalRepository withdrawals,
                             WithdrawalOtpStore otps, OtpCodes codes, WithdrawalOtpMailSender mail,
                             PasswordHasher hasher, PasswordChangeAttemptLimiter attempts,
                             MemberAuthStateRevoker revoker, Duration lockTimeout, Clock clock) {
        this.members = members;
        this.sessions = sessions;
        this.withdrawals = withdrawals;
        this.otps = otps;
        this.codes = codes;
        this.mail = mail;
        this.hasher = hasher;
        this.attempts = attempts;
        this.revoker = revoker;
        this.lockTimeout = lockTimeout;
        this.clock = clock;
    }

    /**
     * GOOGLE 회원에게 탈퇴 OTP를 보내고 만료 시각을 돌려준다(MB-D046 ①). 예상 memberId 검증이 첫 단계다(MB-D048): 다르면 회원 조회
     * (상태에 따른 세션 폐기)·발급 제한·메일 발송 전에 409로 끝난다.
     */
    public Instant issueOtp(AuthenticatedMember me, long expectedMemberId) {
        ExpectedMemberCheck.require(me, expectedMemberId);
        Member member = requireActive(me);
        if (member.getAccountType() != AccountType.GOOGLE) {
            throw rejected(MemberErrorCode.WITHDRAWAL_METHOD_MISMATCH);
        }
        Instant now = clock.instant();
        Instant expiresAt = now.plus(OTP_TTL);
        String issueId = RandomTokens.newToken();
        String code = codes.newCode();
        IssueResult issued = otps.issue(new NewWithdrawalOtp(me.memberId(), issueId, me.sessionId(),
                codes.hmac(HMAC_PREFIX + issueId, 1, code), codes.keyId(), expiresAt), now);
        if (!issued.issued()) {
            throw otpRateLimited(issued.retryAfter());
        }
        try {
            mail.send(member.getEmail(), code, expiresAt);
        } catch (RuntimeException ex) {
            boolean cancelled = cancel(me.memberId(), issueId);
            log.warn("탈퇴 OTP 메일 발송 실패: memberId={}, cancelled={}, cause={}", me.memberId(), cancelled,
                    ex.getClass().getSimpleName());
            throw rejected(MemberErrorCode.OTP_DELIVERY_UNAVAILABLE);
        }
        otps.confirmDelivered(me.memberId(), issueId);
        return expiresAt;
    }

    /**
     * 본인 확인(LOCAL 비밀번호, GOOGLE 탈퇴 OTP) 뒤 탈퇴한다(MB-D045). 예상 memberId 검증이 첫 단계다(MB-D048): 다르면 회원 조회
     * (상태에 따른 세션 폐기)·비밀번호 검증과 카운터·OTP 소비·잠금 전에 409로 끝난다.
     */
    public void withdraw(AuthenticatedMember me, long expectedMemberId, String password, String otp) {
        ExpectedMemberCheck.require(me, expectedMemberId);
        Member member = requireActive(me);
        boolean local = member.getAccountType() == AccountType.LOCAL;
        if (local ? password == null || otp != null : otp == null || password != null) {
            throw rejected(MemberErrorCode.WITHDRAWAL_METHOD_MISMATCH);
        }
        String verifiedHash = local ? verifyPassword(member, password) : null;
        if (!local) {
            verifyOtp(me, otp);
        }
        AtomicBoolean redisCalled = new AtomicBoolean();
        try {
            withdrawals.withWithdrawalLock(me.memberId(), lockTimeout,
                    locked -> withdrawLocked(me.memberId(), verifiedHash, locked, redisCalled));
        } catch (PessimisticLockingFailureException ex) {
            if (redisCalled.get()) {
                throw ex; // Redis 뒤의 DB 실패는 경합이 아니다: 500(세션은 이미 폐기됐을 수 있다)
            }
            throw rejected(MemberErrorCode.ADMIN_CHANGE_CONFLICT);
        }
    }

    private Void withdrawLocked(long memberId, String verifiedHash, Optional<Member> locked,
                                AtomicBoolean redisCalled) {
        Member member = locked.orElseThrow(WithdrawalService::unauthenticated);
        if (member.getAccountStatus() == AccountStatus.DISABLED) {
            throw rejected(MemberErrorCode.ACCOUNT_DISABLED);
        }
        if (member.getAccountStatus() != AccountStatus.ACTIVE) {
            throw unauthenticated();
        }
        if (verifiedHash != null && !verifiedHash.equals(member.getPasswordHash())) {
            throw rejected(MemberErrorCode.PASSWORD_CHANGE_CONFLICT); // 확인한 비밀번호가 그 사이 바뀌었다
        }
        if (member.getRole() == MemberRole.ADMIN && withdrawals.countActiveAdminsExcept(memberId) < 1) {
            throw rejected(MemberErrorCode.LAST_ADMIN_PROTECTED);
        }
        if (member.getAccountType() == AccountType.GOOGLE) {
            withdrawals.deleteLinks(memberId);
        }
        if (withdrawals.anonymize(memberId, clock.instant()) != 1) {
            // 잠금을 쥔 ACTIVE 행이므로 생기지 않는다. 생기면 아무것도 바꾸지 않고 롤백한다
            throw new IllegalStateException("잠금을 쥔 회원 행을 탈퇴 처리하지 못했다");
        }
        redisCalled.set(true);
        revoker.revoke(memberId, Scope.WITHDRAW);
        return null;
    }

    private String verifyPassword(Member member, String password) {
        long memberId = member.getId();
        attempts.blockedFor(memberId).ifPresent(left -> {
            throw passwordBlocked(left);
        });
        String hash = member.getPasswordHash();
        if (hash == null || !hasher.matches(password, hash)) {
            FailureOutcome outcome = attempts.recordFailure(memberId);
            if (outcome.blocked()) {
                throw passwordBlocked(outcome.retryAfter());
            }
            throw rejected(MemberErrorCode.CURRENT_PASSWORD_MISMATCH);
        }
        attempts.recordSuccess(memberId);
        return hash;
    }

    private void verifyOtp(AuthenticatedMember me, String otp) {
        String issueId = otps.currentIssueId(me.memberId())
                .orElseThrow(() -> rejected(MemberErrorCode.WITHDRAWAL_OTP_INVALID));
        VerifyResult result = otps.verify(me.memberId(), issueId, me.sessionId(),
                codes.hmac(HMAC_PREFIX + issueId, 1, otp), clock.instant());
        switch (result.status()) {
            case MATCH -> {
            }
            case MISMATCH -> throw rejected(MemberErrorCode.WITHDRAWAL_OTP_MISMATCH);
            case INVALID -> throw rejected(MemberErrorCode.WITHDRAWAL_OTP_INVALID);
            case RATE_LIMITED -> throw otpRateLimited(result.retryAfter());
            default -> throw new IllegalStateException("모르는 탈퇴 OTP 검증 결과");
        }
    }

    private Member requireActive(AuthenticatedMember me) {
        Optional<Member> found = members.findById(me.memberId());
        AccountStatus status = found.map(Member::getAccountStatus).orElse(null);
        if (status == AccountStatus.ACTIVE) {
            return found.get();
        }
        sessions.revoke(me.sessionId(), me.memberId());
        if (status == AccountStatus.DISABLED) {
            throw rejected(MemberErrorCode.ACCOUNT_DISABLED);
        }
        throw unauthenticated(); // 없음·PENDING·WITHDRAWN
    }

    /** 보상 실패(저장소 장애)는 메일 발송 실패 응답을 바꾸지 않는다. 남는 OTP는 회원이 모르므로 쓸 수 없고 5분 뒤 사라진다. */
    private boolean cancel(long memberId, String issueId) {
        try {
            otps.cancel(memberId, issueId);
            return true;
        } catch (RuntimeException ex) {
            return false;
        }
    }

    private static BusinessException unauthenticated() {
        return new BusinessException(CommonErrorCode.UNAUTHENTICATED, AUTHENTICATION_REQUIRED);
    }

    private static TooManyRequestsException passwordBlocked(Duration retryAfter) {
        MemberErrorCode code = MemberErrorCode.PASSWORD_CHANGE_TEMPORARILY_BLOCKED;
        return new TooManyRequestsException(code, code.detail(), retryAfter);
    }

    private static TooManyRequestsException otpRateLimited(Duration retryAfter) {
        MemberErrorCode code = MemberErrorCode.OTP_RATE_LIMITED;
        return new TooManyRequestsException(code, code.detail(), retryAfter);
    }

    private static BusinessException rejected(MemberErrorCode code) {
        return new BusinessException(code, code.detail());
    }
}
