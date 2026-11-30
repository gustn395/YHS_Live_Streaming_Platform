package com.yhs.livestreaming.member.app.credential;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.global.auth.LoginSessionStoreUnavailableException;
import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.member.app.MemberErrorCode;
import com.yhs.livestreaming.member.app.credential.CredentialChangeStore.Result;
import com.yhs.livestreaming.member.app.credential.PasswordResetTokenStore.IssueResult;
import com.yhs.livestreaming.member.app.limit.LoginAttemptLimiter;
import com.yhs.livestreaming.member.app.password.BreachedPasswordChecker;
import com.yhs.livestreaming.member.app.password.PasswordPolicy;
import com.yhs.livestreaming.member.app.session.RandomTokens;
import com.yhs.livestreaming.member.domain.AccountStatus;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.RejectedExecutionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * MB-T075·MB-T077(서비스)·MB-T080 일부: 비밀번호 재설정 요청·확정(MB-D034, MB-D035 ①).
 */
@ExtendWith(OutputCaptureExtension.class)
class PasswordResetServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-29T05:00:00Z");
    private static final String OLD = "old password 1";
    private static final String NEW = "brand new secret 9";
    private static final String TOKEN = "T".repeat(43);
    private static final String TOKEN_HASH = RandomTokens.sha256Hex(TOKEN);

    private final CredentialFakes.Members members = new CredentialFakes.Members();
    private final CredentialFakes.Hasher hasher = new CredentialFakes.Hasher();
    private final CredentialFakes.Breached breached = new CredentialFakes.Breached();
    private final CredentialFakes.Credentials credentials = new CredentialFakes.Credentials();
    private final Tokens tokens = new Tokens();
    private final List<String[]> mails = new ArrayList<>();
    private final List<String> clearedLogins = new ArrayList<>();
    private RuntimeException mailFailure;
    private RuntimeException dispatchFailure;
    private final PasswordResetService service = new PasswordResetService(members, hasher,
            new NewPasswordCheck(new PasswordPolicy(), breached), credentials, tokens,
            (email, link) -> {
                if (mailFailure != null) {
                    throw mailFailure;
                }
                mails.add(new String[] {email, link});
            },
            job -> {
                if (dispatchFailure != null) {
                    throw dispatchFailure;
                }
                job.run();
            },
            new ClearOnlyLoginAttempts(), new MemberPasswordResetProperties("https://app.test"),
            () -> TOKEN, Clock.fixed(NOW, ZoneOffset.UTC));

    {
        credentials.members = members;
    }

    private void member(AccountStatus status) {
        members.add(CredentialFakes.local(1L, "tester01", "pw:" + OLD, status));
    }

    // ----- 요청 -----

    @Test
    void activeLocalMemberGetsALinkWithTheTokenInTheFragment() { // MB-T075
        member(AccountStatus.ACTIVE);

        service.request("Tester01@Example.com ");

        assertThat(tokens.issued).containsExactly("1:" + TOKEN_HASH);
        assertThat(mails).hasSize(1);
        assertThat(mails.get(0)[0]).isEqualTo("tester01@example.com");
        assertThat(mails.get(0)[1]).isEqualTo("https://app.test/password-reset#token=" + TOKEN);
    }

    @Test
    void unknownGooglePendingOrDisabledGetNoMailAndNoError() { // MB-T075
        assertThatCode(() -> service.request("nobody@example.com")).doesNotThrowAnyException();

        members.add(CredentialFakes.google(2L));
        service.request("g2@example.com");
        member(AccountStatus.PENDING);
        service.request("tester01@example.com");
        member(AccountStatus.DISABLED);
        service.request("tester01@example.com");

        assertThat(tokens.issued).isEmpty();
        assertThat(mails).isEmpty();
    }

    @Test
    void reservedInvalidDomainEmailGetsNoMailEvenForAnExistingRow() { // MB-T125, MB-D045 ⑦: 기존 행은 바꾸지 않고 보내지도 않는다
        member(AccountStatus.ACTIVE);
        org.springframework.test.util.ReflectionTestUtils.setField(members.byId.get(1L), "email",
                "withdrawn-1@withdrawn.invalid");

        assertThatCode(() -> service.request("withdrawn-1@withdrawn.invalid")).doesNotThrowAnyException();

        assertThat(tokens.issued).isEmpty();
        assertThat(mails).isEmpty();
    }

    @Test
    void memberLimitSkipsTheMailAndOnlyWarnsWithoutEmail(CapturedOutput output) { // MB-T075(MB-D034 ①: WARN만)
        member(AccountStatus.ACTIVE);
        tokens.issueResult = IssueResult.LIMITED;

        service.request("tester01@example.com");

        assertThat(mails).isEmpty();
        assertThat(output).contains("회원 단위 제한").doesNotContain("tester01@example.com").doesNotContain(TOKEN);
    }

    @Test
    void storeOrMailFailureIsLoggedWithoutEmailOrToken(CapturedOutput output) { // MB-T075
        member(AccountStatus.ACTIVE);
        mailFailure = new IllegalStateException("smtp said no to tester01@example.com");
        assertThatCode(() -> service.request("tester01@example.com")).doesNotThrowAnyException();

        tokens.issueFailure = new LoginSessionStoreUnavailableException("down", null);
        assertThatCode(() -> service.request("tester01@example.com")).doesNotThrowAnyException();

        assertThat(output).contains("재설정").doesNotContain("tester01@example.com").doesNotContain(TOKEN)
                .doesNotContain(TOKEN_HASH);
    }

    @Test
    void submitHandsTheWorkToTheDispatcherAndSwallowsRejection(CapturedOutput output) { // MB-T075
        member(AccountStatus.ACTIVE);
        service.submit("tester01@example.com");
        assertThat(mails).hasSize(1);

        dispatchFailure = new RejectedExecutionException("queue full");
        assertThatCode(() -> service.submit("tester01@example.com")).doesNotThrowAnyException();
        assertThat(output).contains("재설정").doesNotContain("tester01@example.com");
    }

    // ----- 확정 -----

    @Test
    void confirmChangesTheHashAndRevokesEverythingInsideTheLock() { // MB-T077·MB-D035 ①
        member(AccountStatus.ACTIVE);
        tokens.current.put(TOKEN_HASH, 1L);

        service.confirm(TOKEN, NEW);

        assertThat(members.updates).containsExactly("pw:" + NEW + "@locked");
        assertThat(credentials.calls).containsExactly("reset:1:" + TOKEN_HASH + "@locked");
        assertThat(clearedLogins).containsExactly("tester01");
    }

    @Test
    void malformedUnknownOrStaleTokenIsTheSameBadRequest() { // MB-T077
        member(AccountStatus.ACTIVE);

        assertThat(code(() -> service.confirm("short", NEW))).isEqualTo(MemberErrorCode.PASSWORD_RESET_TOKEN_INVALID);
        assertThat(code(() -> service.confirm(TOKEN, NEW))).isEqualTo(MemberErrorCode.PASSWORD_RESET_TOKEN_INVALID);
        assertThat(members.updates).isEmpty();
    }

    @Test
    void inactiveMemberConsumesTheTokenAndGetsTheSameError() { // MB-T077
        member(AccountStatus.DISABLED);
        tokens.current.put(TOKEN_HASH, 1L);

        assertThat(code(() -> service.confirm(TOKEN, NEW))).isEqualTo(MemberErrorCode.PASSWORD_RESET_TOKEN_INVALID);
        assertThat(tokens.discarded).containsExactly(TOKEN_HASH);
        assertThat(members.updates).isEmpty();
    }

    @Test
    void policyViolationOrUncheckablePasswordKeepsTheToken() { // MB-T077
        member(AccountStatus.ACTIVE);
        tokens.current.put(TOKEN_HASH, 1L);

        assertThatThrownBy(() -> service.confirm(TOKEN, "short")).isInstanceOf(NewPasswordRejectedException.class);
        breached.result = BreachedPasswordChecker.Result.UNAVAILABLE;
        assertThat(code(() -> service.confirm(TOKEN, NEW))).isEqualTo(MemberErrorCode.PASSWORD_CHECK_UNAVAILABLE);

        assertThat(tokens.discarded).isEmpty();
        assertThat(credentials.calls).isEmpty();
        assertThat(tokens.current).containsKey(TOKEN_HASH);
    }

    @Test
    void tokenConsumedByAnotherRequestRollsBack() { // MB-T077·MB-T078
        member(AccountStatus.ACTIVE);
        tokens.current.put(TOKEN_HASH, 1L);
        credentials.next = Result.TOKEN_INVALID;

        assertThat(code(() -> service.confirm(TOKEN, NEW))).isEqualTo(MemberErrorCode.PASSWORD_RESET_TOKEN_INVALID);
        assertThat(clearedLogins).isEmpty();
    }

    @Test
    void passwordChangedConcurrentlyIsTheSameTokenError() { // MB-D035 ①: 0행
        member(AccountStatus.ACTIVE);
        tokens.current.put(TOKEN_HASH, 1L);
        members.forcedUpdateRows = 0;

        assertThat(code(() -> service.confirm(TOKEN, NEW))).isEqualTo(MemberErrorCode.PASSWORD_RESET_TOKEN_INVALID);
        assertThat(credentials.calls).isEmpty();
    }

    @Test
    void redisFailureInsideTheLockPropagates() { // MB-T080
        member(AccountStatus.ACTIVE);
        tokens.current.put(TOKEN_HASH, 1L);
        credentials.failure = new LoginSessionStoreUnavailableException("down", null);

        assertThatThrownBy(() -> service.confirm(TOKEN, NEW)).isInstanceOf(LoginSessionStoreUnavailableException.class);
        assertThat(clearedLogins).isEmpty();
    }

    private static Object code(Runnable call) {
        try {
            call.run();
        } catch (BusinessException ex) {
            return ex.errorCode();
        }
        throw new AssertionError("BusinessException이 나지 않았다");
    }

    private static final class Tokens implements PasswordResetTokenStore {
        final List<String> issued = new ArrayList<>();
        final List<String> discarded = new ArrayList<>();
        final Map<String, Long> current = new HashMap<>();
        IssueResult issueResult = IssueResult.ISSUED;
        RuntimeException issueFailure;

        @Override
        public IssueResult issue(long memberId, String tokenHash) {
            if (issueFailure != null) {
                throw issueFailure;
            }
            if (issueResult == IssueResult.ISSUED) {
                issued.add(memberId + ":" + tokenHash);
                current.put(tokenHash, memberId);
            }
            return issueResult;
        }

        @Override
        public OptionalLong findMember(String tokenHash) {
            Long member = current.get(tokenHash);
            return member == null ? OptionalLong.empty() : OptionalLong.of(member);
        }

        @Override
        public void discard(String tokenHash) {
            discarded.add(tokenHash);
            current.remove(tokenHash);
        }
    }

    private final class ClearOnlyLoginAttempts implements LoginAttemptLimiter {
        @Override
        public Optional<Duration> blockedFor(String username) {
            throw new UnsupportedOperationException();
        }

        @Override
        public FailureOutcome recordFailure(String username) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<Duration> recordSuccess(String username) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void clear(String username) {
            clearedLogins.add(username);
        }
    }
}
