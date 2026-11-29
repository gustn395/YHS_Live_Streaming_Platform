package com.yhs.livestreaming.member.app.login;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.global.auth.AuthenticatedMember;
import com.yhs.livestreaming.global.auth.LoginSessionStoreUnavailableException;
import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.global.security.jwt.AccessTokenIssuer;
import com.yhs.livestreaming.global.security.jwt.IssuedAccessToken;
import com.yhs.livestreaming.member.app.MemberErrorCode;
import com.yhs.livestreaming.member.app.MemberRepository;
import com.yhs.livestreaming.member.app.oauth.GoogleAccountRepository;
import com.yhs.livestreaming.member.app.oauth.FakeGoogleAccounts;
import com.yhs.livestreaming.member.app.otp.VerifiedOtp;
import com.yhs.livestreaming.member.app.password.CredentialFingerprint;
import com.yhs.livestreaming.member.app.session.LoginSessionStore;
import com.yhs.livestreaming.member.app.session.LoginSessionStore.CreateResult;
import com.yhs.livestreaming.member.app.session.LoginSessionStore.RevokeResult;
import com.yhs.livestreaming.member.app.session.NewLoginSession;
import com.yhs.livestreaming.member.domain.AccountStatus;
import com.yhs.livestreaming.member.domain.Member;
import com.yhs.livestreaming.member.domain.MemberRole;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionSystemException;

/**
 * MB-T022·MB-T027·MB-T030(서비스): OTP 성공 뒤 상태 재확인 → 조건부 활성화 → 세션·Refresh 저장 → Access 발급(MB-D011, MB-D014).
 */
class LoginCompletionServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-26T10:00:00Z");

    private final LoginFakes.Members members = new LoginFakes.Members();
    private final FakeGoogleAccounts googleAccounts = new FakeGoogleAccounts();
    private final List<NewLoginSession> stored = new ArrayList<>();
    private final Deque<CreateResult> createResults = new ArrayDeque<>();
    private RuntimeException storeFailure;
    private final List<String> issuedFor = new ArrayList<>();
    private final LoginCompletionService service = newService(members, new FakeLoginSessions() {
        @Override
        public CreateResult create(NewLoginSession session) {
            if (storeFailure != null) {
                throw storeFailure;
            }
            stored.add(session);
            return createResults.isEmpty() ? CreateResult.CREATED : createResults.pop();
        }
    }, (memberId, role, sessionId, sessionExpiresAt) -> {
        issuedFor.add(memberId + ":" + role + ":" + sessionId);
        return new IssuedAccessToken("jwt-" + sessionId, NOW.plus(Duration.ofMinutes(15)));
    }, Clock.fixed(NOW, ZoneOffset.UTC), googleAccounts);

    /** 이전 세션 폐기기는 같은 세션 저장소 대역을 쓴다(호출을 그 대역으로 관찰한다). */
    private static LoginCompletionService newService(MemberRepository members, LoginSessionStore sessions,
                                                     AccessTokenIssuer issuer, Clock clock,
                                                     GoogleAccountRepository googleAccounts) {
        return new LoginCompletionService(members, sessions, issuer, clock, googleAccounts,
                new PreviousSessionRevoker(sessions));
    }

    /** LOCAL 회원(해시 "h")을 1차 인증한 Challenge의 검증 결과. */
    private static VerifiedOtp local(long memberId) {
        return new VerifiedOtp(memberId, "local@example.com", CredentialFingerprint.of("h"));
    }

    @Test
    void localCompletionStoresTheSessionWhileHoldingTheMemberRowLock() { // MB-T081(MB-D035 ③)
        members.add(LoginFakes.member(1L, "tester01", "h", AccountStatus.ACTIVE, NOW));
        List<Boolean> lockedAtCreate = new ArrayList<>();
        LoginCompletionService locking = newService(members, new FakeLoginSessions() {
            @Override
            public CreateResult create(NewLoginSession session) {
                lockedAtCreate.add(members.locked);
                return CreateResult.CREATED;
            }
        }, (memberId, role, sessionId, sessionExpiresAt) -> new IssuedAccessToken("jwt", NOW.plusSeconds(900)),
                Clock.fixed(NOW, ZoneOffset.UTC), googleAccounts);

        locking.complete(local(1L), PreviousSession.NONE);

        assertThat(members.lockCalls).isEqualTo(1);
        assertThat(lockedAtCreate).containsExactly(true);
    }

    @Test
    void pendingActivationCommitsBeforeTheLockAndSurvivesASessionStoreFailure() { // MB-T030·MB-D035 ③(S4 Q1=a)
        members.add(LoginFakes.member(1L, "tester01", "h", AccountStatus.PENDING, NOW.minus(Duration.ofHours(2))));
        storeFailure = new LoginSessionStoreUnavailableException("down", null);

        assertThatThrownBy(() -> service.complete(local(1L), PreviousSession.NONE)).isInstanceOf(LoginSessionStoreUnavailableException.class);

        assertThat(members.lockedAtActivate).containsExactly(false); // 잠금 트랜잭션 밖(별도 커밋)
        assertThat(members.byId.get(1L).getAccountStatus()).isEqualTo(AccountStatus.ACTIVE);
        assertThat(members.byId.get(1L).isEmailVerified()).isTrue();
        assertThat(members.lockCalls).isEqualTo(1);
    }

    @Test
    void passwordResetBetweenActivationAndSessionRefusesTheOldCredential() { // MB-T081·MB-D035 ③(S4 Q1=a)
        members.add(LoginFakes.member(1L, "tester01", "h", AccountStatus.PENDING, NOW.minus(Duration.ofHours(2))));
        members.onActivate = () -> {
            // 활성화 커밋 직후 ACTIVE가 된 회원의 비밀번호가 재설정됐다
            ReflectionTestUtils.setField(members.byId.get(1L), "passwordHash", "h-reset");
        };

        assertThat(failure(() -> service.complete(local(1L), PreviousSession.NONE)).errorCode()).isEqualTo(MemberErrorCode.LOGIN_FAILED);
        assertThat(stored).isEmpty();
        assertThat(issuedFor).isEmpty();
    }

    @Test
    void memberDisabledBetweenActivationAndSessionGetsNoSession() { // MB-D035 ③: 잠금 안에서 상태 재확인
        members.add(LoginFakes.member(1L, "tester01", "h", AccountStatus.PENDING, NOW.minus(Duration.ofHours(2))));
        LoginCompletionService racing = newService(members, new FakeLoginSessions() {
            @Override
            public CreateResult create(NewLoginSession session) {
                stored.add(session);
                return CreateResult.CREATED;
            }
        }, (memberId, role, sessionId, sessionExpiresAt) -> new IssuedAccessToken("jwt", NOW.plusSeconds(900)),
                Clock.fixed(NOW, ZoneOffset.UTC), googleAccounts);
        members.onLockedRead = () -> ReflectionTestUtils.setField(members.byId.get(1L), "accountStatus",
                AccountStatus.DISABLED);

        assertThat(failure(() -> racing.complete(local(1L), PreviousSession.NONE)).errorCode()).isEqualTo(MemberErrorCode.ACCOUNT_DISABLED);
        assertThat(stored).isEmpty();
    }

    @Test
    void passwordChangedSinceThePrimaryAuthenticationRefusesTheLogin() { // MB-T081: 지문 불일치
        members.add(LoginFakes.member(1L, "tester01", "h-new", AccountStatus.ACTIVE, NOW));

        assertThat(failure(() -> service.complete(local(1L), PreviousSession.NONE)).errorCode()).isEqualTo(MemberErrorCode.LOGIN_FAILED);
        assertThat(stored).isEmpty();
        assertThat(issuedFor).isEmpty();
    }

    @Test
    void localChallengeWithoutFingerprintIsRefused() { // MB-T081: 지문이 없는 이전 Challenge
        members.add(LoginFakes.member(1L, "tester01", "h", AccountStatus.ACTIVE, NOW));

        assertThat(failure(() -> service.complete(new VerifiedOtp(1L, "local@example.com", null), PreviousSession.NONE)).errorCode())
                .isEqualTo(MemberErrorCode.LOGIN_FAILED);
        assertThat(stored).isEmpty();
    }

    @Test
    void googleCompletionStoresTheSessionWhileHoldingTheMemberRowLock() { // MB-T097(MB-D040 ①: MB-D035 ③ GOOGLE 부분 변경)
        google(5L, AccountStatus.ACTIVE, "g@example.com", NOW.minus(Duration.ofDays(1)));
        List<Boolean> lockedAtCreate = new ArrayList<>();
        LoginCompletionService locking = newService(members, new FakeLoginSessions() {
            @Override
            public CreateResult create(NewLoginSession session) {
                lockedAtCreate.add(members.locked);
                return CreateResult.CREATED;
            }
        }, (memberId, role, sessionId, sessionExpiresAt) -> new IssuedAccessToken("jwt", NOW.plusSeconds(900)),
                Clock.fixed(NOW, ZoneOffset.UTC), googleAccounts);

        locking.complete(new VerifiedOtp(5L, "g@example.com", null), PreviousSession.NONE);

        assertThat(members.lockCalls).isEqualTo(1);
        assertThat(lockedAtCreate).containsExactly(true);
    }

    @Test
    void activeMemberGetsSessionWithSevenDayAbsoluteExpiryAndHashedRefresh() {
        members.add(LoginFakes.member(1L, "tester01", "h", AccountStatus.ACTIVE, NOW.minusSeconds(10)));

        CompletedLogin login = service.complete(local(1L), PreviousSession.NONE);

        NewLoginSession session = stored.get(0);
        assertThat(session.memberId()).isEqualTo(1L);
        assertThat(session.expiresAt()).isEqualTo(NOW.plus(Duration.ofDays(7)));
        assertThat(session.sessionId()).matches("[A-Za-z0-9_-]{43}");
        assertThat(login.refreshToken()).matches("[A-Za-z0-9_-]{43}");
        assertThat(session.refreshTokenHash()).matches("[0-9a-f]{64}").isNotEqualTo(login.refreshToken())
                .isEqualTo(sha256Hex(login.refreshToken())); // 저장값은 반환한 Refresh 원문의 SHA-256
        assertThat(login.accessToken().value()).isEqualTo("jwt-" + session.sessionId());
        assertThat(login.sessionExpiresAt()).isEqualTo(session.expiresAt());
        assertThat(issuedFor).containsExactly("1:USER:" + session.sessionId());
        assertThat(members.activateCalls).isZero();
    }

    @Test
    void validPendingMemberIsActivatedBeforeTokens() {
        members.add(LoginFakes.member(1L, "tester01", "h", AccountStatus.PENDING, NOW.minus(Duration.ofHours(2))));

        service.complete(local(1L), PreviousSession.NONE);

        assertThat(members.activateCalls).isEqualTo(1);
        assertThat(members.byId.get(1L).getAccountStatus()).isEqualTo(AccountStatus.ACTIVE);
        assertThat(members.byId.get(1L).isEmailVerified()).isTrue();
        assertThat(stored).hasSize(1);
    }

    @Test
    void memberDisabledWhileWaitingForOtpGetsNoTokens() {
        members.add(LoginFakes.member(1L, "tester01", "h", AccountStatus.DISABLED, NOW));

        assertThat(failure(() -> service.complete(local(1L), PreviousSession.NONE)).errorCode()).isEqualTo(MemberErrorCode.ACCOUNT_DISABLED);
        assertThat(stored).isEmpty();
    }

    @Test
    void pendingThatExpiredWhileWaitingGetsGenericFailure() {
        members.add(LoginFakes.member(1L, "tester01", "h", AccountStatus.PENDING, NOW.minus(Duration.ofHours(24))));

        assertThat(failure(() -> service.complete(local(1L), PreviousSession.NONE)).errorCode()).isEqualTo(MemberErrorCode.LOGIN_FAILED);
        assertThat(stored).isEmpty();
    }

    @Test
    void zeroRowActivationRechecksStateAndRefusesTokens() {
        members.add(LoginFakes.member(1L, "tester01", "h", AccountStatus.PENDING, NOW.minus(Duration.ofHours(2))));
        members.activateRows = 0; // 조건부 UPDATE가 0행: 재조회해도 ACTIVE가 아니면 토큰을 주지 않는다

        assertThat(failure(() -> service.complete(local(1L), PreviousSession.NONE)).errorCode()).isEqualTo(MemberErrorCode.LOGIN_FAILED);
        assertThat(stored).isEmpty();
    }

    @Test
    void zeroRowActivationButAlreadyActiveProceeds() {
        members.add(LoginFakes.member(1L, "tester01", "h", AccountStatus.PENDING, NOW.minus(Duration.ofHours(2))));
        members.activateRows = 0;
        // 다른 요청이 먼저 활성화한 상황: 재조회 결과가 ACTIVE
        members.onActivate = () -> org.springframework.test.util.ReflectionTestUtils.setField(
                members.byId.get(1L), "accountStatus", AccountStatus.ACTIVE);

        service.complete(local(1L), PreviousSession.NONE);

        assertThat(stored).hasSize(1);
    }

    @Test
    void missingMemberGetsGenericFailure() {
        assertThat(failure(() -> service.complete(local(99L), PreviousSession.NONE)).errorCode()).isEqualTo(MemberErrorCode.LOGIN_FAILED);
    }

    @Test
    void sessionKeyCollisionRetriesOnceWithNewIdentifiers() {
        members.add(LoginFakes.member(1L, "tester01", "h", AccountStatus.ACTIVE, NOW));
        createResults.add(CreateResult.COLLISION);

        service.complete(local(1L), PreviousSession.NONE);

        assertThat(stored).hasSize(2);
        assertThat(stored.get(0).sessionId()).isNotEqualTo(stored.get(1).sessionId());
    }

    @Test
    void repeatedCollisionOrStoreFailureMeansNoTokens() {
        members.add(LoginFakes.member(1L, "tester01", "h", AccountStatus.ACTIVE, NOW));
        createResults.add(CreateResult.COLLISION);
        createResults.add(CreateResult.COLLISION);

        assertThatThrownBy(() -> service.complete(local(1L), PreviousSession.NONE)).isInstanceOf(LoginSessionStoreUnavailableException.class);

        storeFailure = new LoginSessionStoreUnavailableException("down", null);
        assertThatThrownBy(() -> service.complete(local(1L), PreviousSession.NONE)).isInstanceOf(LoginSessionStoreUnavailableException.class);
    }

    // ----- GOOGLE (MB-D025): OTP 최종 성공 때만 이메일을 Challenge의 수신 주소로 갱신 -----

    private Member google(long id, AccountStatus status, String email, Instant createdAt) {
        Member member = Member.registerGoogle(email, "구글");
        googleAccounts.add("sub-" + id, member, id, createdAt);
        ReflectionTestUtils.setField(member, "accountStatus", status);
        members.add(member);
        return member;
    }

    @Test
    void googlePendingIsActivatedWithTheDeliveryEmailAndGetsASession() { // MB-T046
        Member member = google(5L, AccountStatus.PENDING, "old@example.com", NOW.minus(Duration.ofHours(1)));

        CompletedLogin login = service.complete(new VerifiedOtp(5L, "new@example.com", null), PreviousSession.NONE);

        assertThat(googleAccounts.calls).containsExactly("activate:new@example.com");
        assertThat(member.getAccountStatus()).isEqualTo(AccountStatus.ACTIVE);
        assertThat(member.isEmailVerified()).isTrue();
        assertThat(googleAccounts.linkEmail.get(5L)).isEqualTo("new@example.com");
        assertThat(members.activateCalls).isZero(); // LOCAL 활성화 경로를 쓰지 않는다
        assertThat(login.memberId()).isEqualTo(5L);
        assertThat(stored).hasSize(1);
    }

    @Test
    void googleActiveWithAChangedEmailIsUpdatedAndSameEmailIsLeftAlone() { // MB-T046
        Member member = google(6L, AccountStatus.ACTIVE, "old@example.com", NOW.minus(Duration.ofDays(3)));

        service.complete(new VerifiedOtp(6L, "old@example.com", null), PreviousSession.NONE);
        assertThat(googleAccounts.calls).isEmpty();

        service.complete(new VerifiedOtp(6L, "new@example.com", null), PreviousSession.NONE);
        assertThat(googleAccounts.calls).containsExactly("email:new@example.com");
        assertThat(member.getEmail()).isEqualTo("new@example.com");
    }

    @Test
    void googleEmailUpdateRaceWithDisablingRefusesTheLogin() { // MB-T046: 갱신 0행이면 다시 확인
        Member member = google(6L, AccountStatus.ACTIVE, "old@example.com", NOW.minus(Duration.ofDays(3)));
        LoginCompletionService racing = newService(members, new FakeLoginSessions(),
                (memberId, role, sessionId, sessionExpiresAt) -> {
                    throw new AssertionError("토큰을 발급하면 안 된다");
                }, Clock.fixed(NOW, ZoneOffset.UTC), new FakeGoogleAccounts() {
                    @Override
                    public int updateActiveEmail(long memberId, String email, Instant now) {
                        ReflectionTestUtils.setField(member, "accountStatus", AccountStatus.DISABLED);
                        return 0;
                    }
                });

        assertThat(failure(() -> racing.complete(new VerifiedOtp(6L, "new@example.com", null), PreviousSession.NONE)).errorCode())
                .isEqualTo(MemberErrorCode.ACCOUNT_DISABLED);
        assertThat(member.getEmail()).isEqualTo("old@example.com");
    }

    @Test
    void expiredGooglePendingIsRefusedAndKeepsItsEmail() { // MB-T046
        Member member = google(7L, AccountStatus.PENDING, "old@example.com", NOW.minus(Duration.ofHours(25)));

        assertThat(failure(() -> service.complete(new VerifiedOtp(7L, "new@example.com", null), PreviousSession.NONE)).errorCode())
                .isEqualTo(MemberErrorCode.LOGIN_FAILED);
        assertThat(member.getEmail()).isEqualTo("old@example.com");
        assertThat(googleAccounts.calls).isEmpty();
        assertThat(stored).isEmpty();
    }

    @Test
    void localMemberIgnoresTheDeliveryEmailAndUsesTheLocalActivation() { // MB-T053
        members.add(LoginFakes.member(1L, "tester01", "h", AccountStatus.PENDING, NOW.minusSeconds(10)));

        service.complete(new VerifiedOtp(1L, "tester01@example.com", CredentialFingerprint.of("h")), PreviousSession.NONE);

        assertThat(members.activateCalls).isEqualTo(1);
        assertThat(googleAccounts.calls).isEmpty();
    }

    private static String sha256Hex(String value) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(java.nio.charset.StandardCharsets.US_ASCII)));
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static BusinessException failure(Runnable call) {
        try {
            call.run();
        } catch (BusinessException ex) {
            return ex;
        }
        throw new AssertionError("예외가 나야 한다");
    }

    // ----- MB-D040: GOOGLE 로그인 완료 잠금 재확인, 커밋 실패 보상 -----

    @Test
    void googleMemberDisabledBeforeTheLockGetsNoSession() { // MB-T097
        google(5L, AccountStatus.ACTIVE, "g@example.com", NOW.minus(Duration.ofDays(1)));
        members.onLockedRead = () -> ReflectionTestUtils.setField(members.byId.get(5L), "accountStatus",
                AccountStatus.DISABLED);

        assertThatThrownBy(() -> service.complete(new VerifiedOtp(5L, "g@example.com", null), PreviousSession.NONE))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(MemberErrorCode.ACCOUNT_DISABLED));
        assertThat(stored).isEmpty();
    }

    @Test
    void googleEmailThatNoLongerMatchesTheDeliveryAddressIsRefused() { // MB-T097
        google(5L, AccountStatus.ACTIVE, "g@example.com", NOW.minus(Duration.ofDays(1)));
        members.onLockedRead = () -> ReflectionTestUtils.setField(members.byId.get(5L), "email", "other@example.com");

        assertThatThrownBy(() -> service.complete(new VerifiedOtp(5L, "g@example.com", null), PreviousSession.NONE))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(MemberErrorCode.LOGIN_FAILED));
        assertThat(stored).isEmpty();
    }

    @Test
    void theRoleReadUnderTheLockIsUsedForTheToken() { // MB-T097: 최신 role(LOCAL·GOOGLE)
        google(5L, AccountStatus.ACTIVE, "g@example.com", NOW.minus(Duration.ofDays(1)));
        members.add(LoginFakes.member(1L, "tester01", "h", AccountStatus.ACTIVE, NOW));
        members.onLockedRead = () -> {
            ReflectionTestUtils.setField(members.byId.get(5L), "role", MemberRole.ADMIN);
            ReflectionTestUtils.setField(members.byId.get(1L), "role", MemberRole.ADMIN);
        };

        assertThat(service.complete(new VerifiedOtp(5L, "g@example.com", null), PreviousSession.NONE).role()).isEqualTo("ADMIN");
        assertThat(service.complete(local(1L), PreviousSession.NONE).role()).isEqualTo("ADMIN");
        assertThat(issuedFor).allSatisfy(entry -> assertThat(entry).contains(":ADMIN:"));
    }

    @Test
    void googleActivationSurvivesASessionStoreFailure() { // MB-T097: 활성화·이메일 갱신은 별도 커밋
        google(5L, AccountStatus.PENDING, "old@example.com", NOW.minus(Duration.ofHours(1)));
        storeFailure = new LoginSessionStoreUnavailableException("down", null);

        assertThatThrownBy(() -> service.complete(new VerifiedOtp(5L, "new@example.com", null), PreviousSession.NONE))
                .isInstanceOf(LoginSessionStoreUnavailableException.class);
        assertThat(members.byId.get(5L).getAccountStatus()).isEqualTo(AccountStatus.ACTIVE);
        assertThat(googleAccounts.calls).contains("activate:new@example.com");
    }

    /** 세션을 실제로 저장하는(보상 폐기를 확인할 수 있는) 대역과 서비스. */
    private final FakeLoginSessions recording = new FakeLoginSessions() {
        @Override
        public CreateResult create(NewLoginSession session) {
            if (!createResults.isEmpty() && createResults.peek() == CreateResult.COLLISION) {
                return createResults.pop();
            }
            put(session.sessionId(), session.memberId(), session.refreshTokenHash(), session.expiresAt());
            stored.add(session);
            if (storeFailure != null) {
                throw storeFailure; // 저장은 됐지만 결과를 확인하지 못함
            }
            return CreateResult.CREATED;
        }
    };
    private final LoginCompletionService compensating = newService(members, recording,
            (memberId, role, sessionId, sessionExpiresAt) -> new IssuedAccessToken("jwt-" + sessionId,
                    NOW.plusSeconds(900)), Clock.fixed(NOW, ZoneOffset.UTC), googleAccounts);

    @Test
    void commitFailureRevokesTheNewSessionAndKeepsTheOriginalException() { // MB-T098(LOCAL·GOOGLE)
        members.add(LoginFakes.member(1L, "tester01", "h", AccountStatus.ACTIVE, NOW));
        google(5L, AccountStatus.ACTIVE, "g@example.com", NOW.minus(Duration.ofDays(1)));
        recording.put("E".repeat(43), 1L, "e".repeat(64), NOW.plusSeconds(600)); // 같은 회원의 다른 기존 세션
        members.commitFailure = new TransactionSystemException("commit");

        assertThatThrownBy(() -> compensating.complete(local(1L), PreviousSession.NONE)).isSameAs(members.commitFailure);
        assertThatThrownBy(() -> compensating.complete(new VerifiedOtp(5L, "g@example.com", null), PreviousSession.NONE))
                .isSameAs(members.commitFailure);

        assertThat(stored).hasSize(2);
        assertThat(recording.revoked).containsExactly(stored.get(0).sessionId(), stored.get(1).sessionId());
        assertThat(recording.sessions).containsOnlyKeys("E".repeat(43));
    }

    @Test
    void unknownSessionCreateResultIsCompensated() { // MB-T098: 결과 미확인이어도 보상 대상을 잃지 않음
        members.add(LoginFakes.member(1L, "tester01", "h", AccountStatus.ACTIVE, NOW));
        storeFailure = new LoginSessionStoreUnavailableException("timeout", null);

        assertThatThrownBy(() -> compensating.complete(local(1L), PreviousSession.NONE)).isSameAs(storeFailure);

        assertThat(recording.revoked).containsExactly(stored.get(0).sessionId());
        assertThat(recording.sessions).isEmpty();
    }

    @Test
    void explicitCollisionsAreNeverCompensated() { // MB-T098: 명시적 충돌이면 기존 세션을 지우지 않음
        members.add(LoginFakes.member(1L, "tester01", "h", AccountStatus.ACTIVE, NOW));
        createResults.add(CreateResult.COLLISION);
        createResults.add(CreateResult.COLLISION);

        assertThatThrownBy(() -> compensating.complete(local(1L), PreviousSession.NONE))
                .isInstanceOf(LoginSessionStoreUnavailableException.class);

        assertThat(recording.revoked).isEmpty();
    }

    @Test
    void compensationFailureKeepsTheOriginalException() { // MB-T098
        members.add(LoginFakes.member(1L, "tester01", "h", AccountStatus.ACTIVE, NOW));
        members.commitFailure = new TransactionSystemException("commit");
        recording.revokeFailure = new LoginSessionStoreUnavailableException("down", null);

        assertThatThrownBy(() -> compensating.complete(local(1L), PreviousSession.NONE)).isSameAs(members.commitFailure);
    }

    // ----- MB-T102 이전 세션 폐기 시점(MB-D041 ②) -----

    private static final String PREVIOUS_SID = "P".repeat(43);
    private static final String OTHER_DEVICE_SID = "O".repeat(43);

    private PreviousSession previousOf(long memberId) {
        recording.put(PREVIOUS_SID, memberId, "p".repeat(64), NOW.plusSeconds(600));
        recording.put(OTHER_DEVICE_SID, memberId, "o".repeat(64), NOW.plusSeconds(600));
        return new PreviousSession(new AuthenticatedMember(memberId, "USER", PREVIOUS_SID), null);
    }

    @Test
    void successfulLocalAndGoogleCompletionRevokesThePreviousSessionAfterTheLockIsReleased() { // MB-T102
        members.add(LoginFakes.member(1L, "tester01", "h", AccountStatus.ACTIVE, NOW));
        google(5L, AccountStatus.ACTIVE, "g@example.com", NOW.minus(Duration.ofDays(1)));
        List<Boolean> lockedAtRevoke = new ArrayList<>();
        FakeLoginSessions observing = new FakeLoginSessions() {
            @Override
            public CreateResult create(NewLoginSession session) {
                return recording.create(session);
            }

            @Override
            public RevokeResult revoke(String sessionId, long memberId) {
                lockedAtRevoke.add(members.locked);
                return recording.revoke(sessionId, memberId);
            }
        };
        LoginCompletionService observed = newService(members, observing,
                (memberId, role, sessionId, sessionExpiresAt) -> new IssuedAccessToken("jwt", NOW.plusSeconds(900)),
                Clock.fixed(NOW, ZoneOffset.UTC), googleAccounts);

        observed.complete(local(1L), previousOf(1L));
        assertThat(recording.revoked).containsExactly(PREVIOUS_SID);
        observed.complete(new VerifiedOtp(5L, "g@example.com", null), previousOf(5L));

        assertThat(recording.revoked).containsExactly(PREVIOUS_SID, PREVIOUS_SID);
        assertThat(lockedAtRevoke).containsExactly(false, false); // 잠금 트랜잭션이 끝난 뒤
        assertThat(recording.sessions).containsKey(OTHER_DEVICE_SID); // 다른 기기 세션은 그대로
        assertThat(recording.sessions.keySet()).containsAll(stored.stream().map(NewLoginSession::sessionId).toList());
    }

    @Test
    void failedCompletionNeverRevokesThePreviousSession() { // MB-T102: 상태·지문·저장·커밋 실패
        members.add(LoginFakes.member(1L, "tester01", "h", AccountStatus.ACTIVE, NOW));
        members.add(LoginFakes.member(2L, "tester02", "h", AccountStatus.DISABLED, NOW));
        members.add(LoginFakes.member(3L, "tester03", "changed", AccountStatus.ACTIVE, NOW));

        assertThatThrownBy(() -> compensating.complete(local(2L), previousOf(2L))).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> compensating.complete(local(3L), previousOf(3L))).isInstanceOf(BusinessException.class);
        members.commitFailure = new TransactionSystemException("commit");
        assertThatThrownBy(() -> compensating.complete(local(1L), previousOf(1L))).isSameAs(members.commitFailure);
        members.commitFailure = null;
        storeFailure = new LoginSessionStoreUnavailableException("timeout", null);
        assertThatThrownBy(() -> compensating.complete(local(1L), previousOf(1L))).isSameAs(storeFailure);

        assertThat(recording.revoked).doesNotContain(PREVIOUS_SID);
        assertThat(recording.sessions).containsKey(PREVIOUS_SID);
    }

    @Test
    void previousSessionRevocationFailureStillCompletesTheLogin() { // MB-T101·MB-D041 ③
        members.add(LoginFakes.member(1L, "tester01", "h", AccountStatus.ACTIVE, NOW));
        PreviousSession previous = previousOf(1L);
        recording.failRevokeFor.add(PREVIOUS_SID);

        CompletedLogin login = compensating.complete(local(1L), previous);

        assertThat(login.memberId()).isEqualTo(1L);
        assertThat(recording.sessions).containsKey(stored.get(0).sessionId()); // 새 세션은 보상 폐기되지 않음
    }

    @Test
    void rejectionsBeforeTheSessionIsCreatedNeedNoCompensation() { // MB-T098
        members.add(LoginFakes.member(1L, "tester01", "h", AccountStatus.DISABLED, NOW));

        assertThatThrownBy(() -> compensating.complete(local(1L), PreviousSession.NONE)).isInstanceOf(BusinessException.class);

        assertThat(stored).isEmpty();
        assertThat(recording.revoked).isEmpty();
    }
}
