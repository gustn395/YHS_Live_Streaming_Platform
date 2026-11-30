package com.yhs.livestreaming.member.app.credential;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.global.auth.AuthenticatedMember;
import com.yhs.livestreaming.global.auth.LoginSessionStoreUnavailableException;
import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import com.yhs.livestreaming.global.error.ErrorCode;
import com.yhs.livestreaming.global.error.TooManyRequestsException;
import com.yhs.livestreaming.member.app.MemberErrorCode;
import com.yhs.livestreaming.member.app.credential.CredentialChangeStore.Result;
import com.yhs.livestreaming.member.app.password.BreachedPasswordChecker;
import com.yhs.livestreaming.member.app.password.PasswordPolicy;
import com.yhs.livestreaming.member.app.password.PasswordViolation;
import com.yhs.livestreaming.member.app.session.LoginSessionStore;
import com.yhs.livestreaming.member.app.session.NewLoginSession;
import com.yhs.livestreaming.member.app.session.RefreshRotation;
import com.yhs.livestreaming.member.app.session.RefreshTokenRecord;
import com.yhs.livestreaming.member.domain.AccountStatus;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/**
 * MB-T072~MB-T074(서비스)·MB-T079·MB-T080 일부: 비밀번호 변경(MB-D033)과 자격 변경 순서(MB-D035 ①).
 */
class PasswordChangeServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-29T05:00:00Z");
    private static final String CURRENT = "old password 1";
    private static final String NEW = "brand new secret 9";
    private static final AuthenticatedMember ME = new AuthenticatedMember(1L, "USER", "S".repeat(43));

    private final CredentialFakes.Members members = new CredentialFakes.Members();
    private final CredentialFakes.Hasher hasher = new CredentialFakes.Hasher();
    private final CredentialFakes.Breached breached = new CredentialFakes.Breached();
    private final CredentialFakes.Attempts attempts = new CredentialFakes.Attempts();
    private final CredentialFakes.Credentials credentials = new CredentialFakes.Credentials();
    private final List<String> revoked = new ArrayList<>();
    private final PasswordChangeService service = new PasswordChangeService(members, new RevokeOnlySessions(),
            hasher, new NewPasswordCheck(new PasswordPolicy(), breached), attempts, credentials,
            Clock.fixed(NOW, ZoneOffset.UTC));

    {
        credentials.members = members;
    }

    private void activeMember() {
        members.add(CredentialFakes.local(1L, "tester01", "pw:" + CURRENT, AccountStatus.ACTIVE));
    }

    @Test
    void changeUpdatesTheHashAndRevokesOtherSessionsInsideTheMemberLock() { // MB-T072·MB-D035 ①
        activeMember();

        service.change(ME, CURRENT, NEW);

        assertThat(members.updates).containsExactly("pw:" + NEW + "@locked");
        assertThat(credentials.calls).containsExactly("change:1:" + ME.sessionId() + "@locked");
        assertThat(attempts.successes).containsExactly(1L);
        assertThat(revoked).isEmpty();
    }

    @Test
    void wrongCurrentPasswordIsBadRequestCountedAndChangesNothing() { // MB-T073·MB-T074
        activeMember();

        assertThat(code(() -> service.change(ME, "not it at all", NEW)))
                .isEqualTo(MemberErrorCode.CURRENT_PASSWORD_MISMATCH);
        assertThat(attempts.failures).containsEntry(1L, 1);
        assertThat(members.updates).isEmpty();
        assertThat(credentials.calls).isEmpty();
        assertThat(revoked).isEmpty(); // 세션 유지
    }

    @Test
    void tenthWrongCurrentPasswordIsTooManyRequests() { // MB-T074
        activeMember();
        for (int i = 0; i < 9; i++) {
            code(() -> service.change(ME, "not it at all", NEW));
        }

        assertThatThrownBy(() -> service.change(ME, "not it at all", NEW))
                .isInstanceOfSatisfying(TooManyRequestsException.class, ex -> {
                    assertThat(ex.errorCode()).isEqualTo(MemberErrorCode.PASSWORD_CHANGE_TEMPORARILY_BLOCKED);
                    assertThat(ex.retryAfter()).isEqualTo(Duration.ofMinutes(15));
                });
    }

    @Test
    void blockedMemberIsRejectedWithoutCheckingThePassword() { // MB-T074
        activeMember();
        attempts.blocked = Duration.ofMinutes(3);

        assertThatThrownBy(() -> service.change(ME, CURRENT, NEW)).isInstanceOf(TooManyRequestsException.class);
        assertThat(hasher.matched).isEmpty();
    }

    @Test
    void newPasswordPolicyViolationsAreReportedWithoutChanging() { // MB-T073
        activeMember();

        assertThatThrownBy(() -> service.change(ME, CURRENT, "short"))
                .isInstanceOfSatisfying(NewPasswordRejectedException.class,
                        ex -> assertThat(ex.violations()).containsExactly(PasswordViolation.TOO_SHORT));
        assertThatThrownBy(() -> service.change(ME, CURRENT, "yhslivestreaming2026"))
                .isInstanceOfSatisfying(NewPasswordRejectedException.class,
                        ex -> assertThat(ex.violations()).containsExactly(PasswordViolation.CONTEXT_WORD));
        assertThat(members.updates).isEmpty();
        assertThat(breached.checked).isEmpty();
    }

    @Test
    void breachedOrUncheckableNewPasswordIsRejected() { // MB-T073
        activeMember();
        breached.result = BreachedPasswordChecker.Result.BREACHED;
        assertThat(code(() -> service.change(ME, CURRENT, NEW))).isEqualTo(MemberErrorCode.PASSWORD_BREACHED);

        breached.result = BreachedPasswordChecker.Result.UNAVAILABLE;
        assertThat(code(() -> service.change(ME, CURRENT, NEW))).isEqualTo(MemberErrorCode.PASSWORD_CHECK_UNAVAILABLE);
        assertThat(members.updates).isEmpty();
    }

    @Test
    void googleMemberCannotChangeAPassword() { // MB-T073
        members.add(CredentialFakes.google(1L));

        assertThat(code(() -> service.change(ME, CURRENT, NEW))).isEqualTo(MemberErrorCode.PASSWORD_CHANGE_NOT_ALLOWED);
        assertThat(hasher.matched).isEmpty();
    }

    @Test
    void disabledMissingOrPendingMemberLosesTheSessionLikeTheProfileApi() { // MB-T073(MB-D028 규칙)
        members.add(CredentialFakes.local(1L, "tester01", "pw:" + CURRENT, AccountStatus.DISABLED));
        assertThat(code(() -> service.change(ME, CURRENT, NEW))).isEqualTo(MemberErrorCode.ACCOUNT_DISABLED);

        members.byId.clear();
        assertThat(code(() -> service.change(ME, CURRENT, NEW))).isEqualTo(CommonErrorCode.UNAUTHENTICATED);

        members.add(CredentialFakes.local(1L, "tester01", "pw:" + CURRENT, AccountStatus.PENDING));
        assertThat(code(() -> service.change(ME, CURRENT, NEW))).isEqualTo(CommonErrorCode.UNAUTHENTICATED);

        assertThat(revoked).containsExactly(ME.sessionId(), ME.sessionId(), ME.sessionId());
        assertThat(members.updates).isEmpty();
    }

    @Test
    void withdrawnMemberLosesTheSessionAndIsUnauthenticated() { // MB-T116, MB-D045 ⑧
        members.add(CredentialFakes.local(1L, "tester01", "pw:" + CURRENT, AccountStatus.WITHDRAWN));

        assertThat(code(() -> service.change(ME, CURRENT, NEW))).isEqualTo(CommonErrorCode.UNAUTHENTICATED);
        assertThat(revoked).containsExactly(ME.sessionId());
        assertThat(members.updates).isEmpty();
    }

    @Test
    void passwordChangedByAnotherRequestBeforeTheLockIsAConflict() { // MB-D035 ①: 잠금 뒤 해시 재확인
        activeMember();
        members.onLock = () -> members.byId.put(1L,
                CredentialFakes.local(1L, "tester01", "pw:someone else", AccountStatus.ACTIVE));

        assertThat(code(() -> service.change(ME, CURRENT, NEW))).isEqualTo(MemberErrorCode.PASSWORD_CHANGE_CONFLICT);
        assertThat(credentials.calls).isEmpty();
    }

    @Test
    void zeroRowUpdateIsAConflictAndRedisIsNotTouched() { // MB-D035 ①
        activeMember();
        members.forcedUpdateRows = 0;

        assertThat(code(() -> service.change(ME, CURRENT, NEW))).isEqualTo(MemberErrorCode.PASSWORD_CHANGE_CONFLICT);
        assertThat(credentials.calls).isEmpty();
    }

    @Test
    void currentSessionGoneDuringTheChangeIsUnauthenticated() { // MB-T073: 요청 세션이 없으면 바꾸지 않음(롤백)
        activeMember();
        credentials.next = Result.CURRENT_SESSION_MISSING;

        assertThat(code(() -> service.change(ME, CURRENT, NEW))).isEqualTo(CommonErrorCode.UNAUTHENTICATED);
    }

    @Test
    void redisFailureInsideTheLockPropagatesSoTheTransactionRollsBack() { // MB-T080
        activeMember();
        credentials.failure = new LoginSessionStoreUnavailableException("down", null);

        assertThatThrownBy(() -> service.change(ME, CURRENT, NEW))
                .isInstanceOf(LoginSessionStoreUnavailableException.class);
        assertThat(credentials.calls).containsExactly("change:1:" + ME.sessionId() + "@locked");
    }

    private static ErrorCode code(Executable call) {
        try {
            call.execute();
        } catch (BusinessException ex) {
            return ex.errorCode();
        } catch (Throwable ex) {
            throw new AssertionError("BusinessException이 아니다: " + ex, ex);
        }
        throw new AssertionError("예외가 나지 않았다");
    }

    /** 세션 폐기만 기록하는 대역. */
    private final class RevokeOnlySessions implements LoginSessionStore {
        @Override
        public CreateResult create(NewLoginSession session) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<RefreshTokenRecord> findRefresh(String refreshTokenHash) {
            throw new UnsupportedOperationException();
        }

        @Override
        public RotateResult rotate(RefreshRotation rotation) {
            throw new UnsupportedOperationException();
        }

        @Override
        public RevokeResult revoke(String sessionId, long memberId) {
            revoked.add(sessionId);
            return RevokeResult.REVOKED;
        }
    }
}
