package com.yhs.livestreaming.member.app.login;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import com.yhs.livestreaming.global.auth.AuthenticatedMember;
import com.yhs.livestreaming.global.auth.LoginSessionStoreUnavailableException;
import com.yhs.livestreaming.member.app.session.RandomTokens;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * MB-T100·MB-T101: OTP 로그인 완료 뒤 이전 로그인 세션 폐기(MB-D041 ①·③). 대상은 요청 쿠키가 증명하는 sid(Access 주체·
 * Refresh 해시, USED 포함)이고, 소유 회원 확인 뒤 폐기한다. 실패는 삼키고 WARN만 남긴다(sid·토큰 미기록, 재시도 없음).
 */
@ExtendWith(OutputCaptureExtension.class)
class PreviousSessionRevokerTest {

    private static final Instant EXPIRES = Instant.parse("2026-12-01T00:00:00Z");
    private static final String SID_A = "A".repeat(43);
    private static final String SID_B = "B".repeat(43);
    private static final String NEW_SID = "N".repeat(43);
    private static final String REFRESH = "R".repeat(43);
    private static final String REFRESH_HASH = RandomTokens.sha256Hex(REFRESH);
    private static final String OTHER_HASH = "0".repeat(64);

    private final FakeLoginSessions sessions = new FakeLoginSessions();
    private final PreviousSessionRevoker revoker = new PreviousSessionRevoker(sessions);

    private static PreviousSession access(long memberId, String sid) {
        return new PreviousSession(new AuthenticatedMember(memberId, "USER", sid), null);
    }

    // ----- MB-T100 대상 결정 -----

    @Test
    void noPreviousCookiesRevokesNothing() {
        revoker.revokeQuietly(PreviousSession.NONE, NEW_SID);
        revoker.revokeQuietly(new PreviousSession(null, "malformed"), NEW_SID);
        revoker.revokeQuietly(new PreviousSession(null, REFRESH), NEW_SID); // 모르는 토큰

        assertThat(sessions.revokeAttempts).isEmpty();
    }

    @Test
    void accessPrincipalSessionIsRevoked() {
        sessions.put(SID_A, 1L, OTHER_HASH, EXPIRES);

        revoker.revokeQuietly(access(1L, SID_A), NEW_SID);

        assertThat(sessions.revoked).containsExactly(SID_A);
    }

    @Test
    void refreshSessionIsRevokedIncludingUsedToken() {
        sessions.put(SID_A, 1L, OTHER_HASH, EXPIRES);
        sessions.refreshes.put(REFRESH_HASH, new FakeLoginSessions.Refresh(SID_A, 1L)); // 교체된(USED) 토큰

        revoker.revokeQuietly(new PreviousSession(null, REFRESH), NEW_SID);

        assertThat(sessions.revoked).containsExactly(SID_A);
    }

    @Test
    void sameSidFromBothCookiesIsRevokedOnce() {
        sessions.put(SID_A, 1L, REFRESH_HASH, EXPIRES);

        revoker.revokeQuietly(new PreviousSession(new AuthenticatedMember(1L, "USER", SID_A), REFRESH), NEW_SID);

        assertThat(sessions.revokeAttempts).containsExactly(SID_A);
    }

    @Test
    void differentSidsFromAccessAndRefreshAreBothRevokedEvenForAnotherMember() {
        sessions.put(SID_A, 1L, OTHER_HASH, EXPIRES);
        sessions.put(SID_B, 2L, REFRESH_HASH, EXPIRES); // 새로 로그인한 회원과 다른 회원의 세션

        revoker.revokeQuietly(new PreviousSession(new AuthenticatedMember(1L, "USER", SID_A), REFRESH), NEW_SID);

        assertThat(sessions.revoked).containsExactlyInAnyOrder(SID_A, SID_B);
    }

    @Test
    void newlyIssuedSidIsNeverRevoked() {
        sessions.put(NEW_SID, 1L, REFRESH_HASH, EXPIRES);

        revoker.revokeQuietly(new PreviousSession(new AuthenticatedMember(1L, "USER", NEW_SID), REFRESH), NEW_SID);

        assertThat(sessions.revokeAttempts).isEmpty();
        assertThat(sessions.sessions).containsKey(NEW_SID);
    }

    @Test
    void malformedRefreshIsNotLookedUp() {
        sessions.findFailure = new IllegalStateException("must not be called");

        revoker.revokeQuietly(new PreviousSession(null, "not-a-token"), NEW_SID);

        assertThat(sessions.revokeAttempts).isEmpty();
    }

    @Test
    void notFoundAndMemberMismatchAreIgnoredWithoutWarn(CapturedOutput output) {
        sessions.put(SID_B, 2L, OTHER_HASH, EXPIRES); // 주체의 회원(1)과 소유자(2)가 다름

        revoker.revokeQuietly(access(1L, SID_A), NEW_SID); // 세션 없음
        revoker.revokeQuietly(access(1L, SID_B), NEW_SID); // 소유자 불일치

        assertThat(sessions.sessions).containsKey(SID_B);
        assertThat(output.getAll()).doesNotContain("WARN");
    }

    // ----- MB-T101 부분 실패 -----

    @Test
    void refreshLookupFailureStillRevokesAccessSession(CapturedOutput output) {
        sessions.put(SID_A, 1L, OTHER_HASH, EXPIRES);
        sessions.findFailure = new LoginSessionStoreUnavailableException("down", null);

        assertThatCode(() -> revoker.revokeQuietly(
                new PreviousSession(new AuthenticatedMember(1L, "USER", SID_A), REFRESH), NEW_SID))
                .doesNotThrowAnyException();

        assertThat(sessions.revoked).containsExactly(SID_A);
        assertThat(output.getAll()).contains("WARN").contains("REFRESH")
                .contains("LoginSessionStoreUnavailableException");
    }

    @Test
    void oneRevokeFailureDoesNotStopTheOtherAndIsNotRetried(CapturedOutput output) {
        sessions.put(SID_A, 1L, OTHER_HASH, EXPIRES);
        sessions.put(SID_B, 2L, REFRESH_HASH, EXPIRES);
        sessions.failRevokeFor.add(SID_A);

        assertThatCode(() -> revoker.revokeQuietly(
                new PreviousSession(new AuthenticatedMember(1L, "USER", SID_A), REFRESH), NEW_SID))
                .doesNotThrowAnyException();

        assertThat(sessions.revokeAttempts).containsExactlyInAnyOrder(SID_A, SID_B); // 각각 1회, 재시도 없음
        assertThat(sessions.revoked).containsExactly(SID_B);
        assertThat(output.getAll()).contains("WARN").contains("ACCESS");
    }

    @Test
    void unexpectedRuntimeFailureIsSwallowed() {
        sessions.put(SID_A, 1L, OTHER_HASH, EXPIRES);
        sessions.revokeFailure = new IllegalStateException("result unknown");

        assertThatCode(() -> revoker.revokeQuietly(access(1L, SID_A), NEW_SID)).doesNotThrowAnyException();
        assertThat(sessions.revokeAttempts).containsExactly(SID_A);
    }

    @Test
    void warnLogNeverContainsSidOrToken(CapturedOutput output) {
        sessions.put(SID_A, 1L, OTHER_HASH, EXPIRES);
        sessions.failRevokeFor.add(SID_A);
        sessions.findFailure = new LoginSessionStoreUnavailableException("down", null);

        revoker.revokeQuietly(new PreviousSession(new AuthenticatedMember(1L, "USER", SID_A), REFRESH), NEW_SID);

        assertThat(output.getAll()).contains("WARN")
                .doesNotContain(SID_A).doesNotContain(REFRESH).doesNotContain(REFRESH_HASH).doesNotContain(NEW_SID);
    }

    @Test
    void previousSessionToStringMasksToken() {
        assertThat(new PreviousSession(null, REFRESH).toString()).doesNotContain(REFRESH);
    }
}
