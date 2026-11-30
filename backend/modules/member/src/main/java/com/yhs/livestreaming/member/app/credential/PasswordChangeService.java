package com.yhs.livestreaming.member.app.credential;

import com.yhs.livestreaming.global.auth.AuthenticatedMember;
import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import com.yhs.livestreaming.global.error.TooManyRequestsException;
import com.yhs.livestreaming.member.app.MemberErrorCode;
import com.yhs.livestreaming.member.app.MemberRepository;
import com.yhs.livestreaming.member.app.limit.LoginAttemptLimiter.FailureOutcome;
import com.yhs.livestreaming.member.app.password.PasswordHasher;
import com.yhs.livestreaming.member.app.session.LoginSessionStore;
import com.yhs.livestreaming.member.domain.AccountStatus;
import com.yhs.livestreaming.member.domain.AccountType;
import com.yhs.livestreaming.member.domain.Member;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import org.springframework.stereotype.Service;

/**
 * 비밀번호 변경(MB-W17, MB-D033, MB-D035 ①).
 * <ol>
 *     <li>회원 재확인: 없음·PENDING이면 요청 세션을 폐기하고 401, DISABLED면 폐기하고 403(MB-D028과 같은 규칙). GOOGLE은 400.</li>
 *     <li>실패 제한 → 현재 비밀번호 확인(PBKDF2) → 새 비밀번호 정책·HIBP. 모두 트랜잭션 밖이다.</li>
 *     <li>회원 행 잠금 트랜잭션: 잠근 행의 해시가 확인 때와 같을 때만 조건부 UPDATE(0행·다르면 409) → Redis 자격 Lua(요청 세션만
 *     남기고 폐기). 자격 Lua가 요청 세션을 찾지 못하면 401로 롤백하고, Redis 장애·결과 미확인 예외도 롤백한다(503).</li>
 * </ol>
 * 요청 세션의 쿠키·CSRF 토큰은 그대로다. 커밋 결과를 확인하지 못한 예외는 공통 처리(500)로 끝난다.
 */
@Service
public class PasswordChangeService {

    static final String AUTHENTICATION_REQUIRED = "인증이 필요합니다.";

    private final MemberRepository members;
    private final LoginSessionStore sessions;
    private final PasswordHasher hasher;
    private final NewPasswordCheck newPasswords;
    private final PasswordChangeAttemptLimiter attempts;
    private final CredentialChangeStore credentials;
    private final Clock clock;

    public PasswordChangeService(MemberRepository members, LoginSessionStore sessions, PasswordHasher hasher,
                                 NewPasswordCheck newPasswords, PasswordChangeAttemptLimiter attempts,
                                 CredentialChangeStore credentials, Clock clock) {
        this.members = members;
        this.sessions = sessions;
        this.hasher = hasher;
        this.newPasswords = newPasswords;
        this.attempts = attempts;
        this.credentials = credentials;
        this.clock = clock;
    }

    public void change(AuthenticatedMember me, String currentPassword, String newPassword) {
        Member member = requireActive(me);
        if (member.getAccountType() != AccountType.LOCAL || member.getPasswordHash() == null) {
            throw rejected(MemberErrorCode.PASSWORD_CHANGE_NOT_ALLOWED);
        }
        attempts.blockedFor(me.memberId()).ifPresent(left -> {
            throw blocked(left);
        });
        String verifiedHash = member.getPasswordHash();
        if (!hasher.matches(currentPassword, verifiedHash)) {
            FailureOutcome outcome = attempts.recordFailure(me.memberId());
            if (outcome.blocked()) {
                throw blocked(outcome.retryAfter());
            }
            throw rejected(MemberErrorCode.CURRENT_PASSWORD_MISMATCH);
        }
        attempts.recordSuccess(me.memberId());
        newPasswords.verify(newPassword, member.getUsername());
        String newHash = hasher.hash(newPassword);

        members.withLockedMember(me.memberId(), locked -> {
            if (locked.isEmpty() || !verifiedHash.equals(locked.get().getPasswordHash())
                    || members.updatePasswordHash(me.memberId(), verifiedHash, newHash, clock.instant()) != 1) {
                throw rejected(MemberErrorCode.PASSWORD_CHANGE_CONFLICT);
            }
            if (credentials.applyChange(me.memberId(), me.sessionId()) != CredentialChangeStore.Result.APPLIED) {
                throw new BusinessException(CommonErrorCode.UNAUTHENTICATED, AUTHENTICATION_REQUIRED);
            }
            return null;
        });
    }

    private Member requireActive(AuthenticatedMember me) {
        Optional<Member> found = members.findById(me.memberId());
        if (found.isEmpty() || found.get().getAccountStatus() == AccountStatus.PENDING
                || found.get().getAccountStatus() == AccountStatus.WITHDRAWN) { // 탈퇴는 없는 회원과 같다(MB-D045 ⑧)
            sessions.revoke(me.sessionId(), me.memberId());
            throw new BusinessException(CommonErrorCode.UNAUTHENTICATED, AUTHENTICATION_REQUIRED);
        }
        if (found.get().getAccountStatus() == AccountStatus.DISABLED) {
            sessions.revoke(me.sessionId(), me.memberId());
            throw rejected(MemberErrorCode.ACCOUNT_DISABLED);
        }
        return found.get();
    }

    private static TooManyRequestsException blocked(Duration retryAfter) {
        MemberErrorCode code = MemberErrorCode.PASSWORD_CHANGE_TEMPORARILY_BLOCKED;
        return new TooManyRequestsException(code, code.detail(), retryAfter);
    }

    private static BusinessException rejected(MemberErrorCode code) {
        return new BusinessException(code, code.detail());
    }
}
