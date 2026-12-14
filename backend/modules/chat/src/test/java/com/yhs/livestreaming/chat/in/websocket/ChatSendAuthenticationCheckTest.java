package com.yhs.livestreaming.chat.in.websocket;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.global.auth.AccessTokenExpiry;
import com.yhs.livestreaming.global.auth.AuthenticatedMember;
import com.yhs.livestreaming.global.auth.LoginSessionStatus;
import com.yhs.livestreaming.global.auth.LoginSessionStoreUnavailableException;
import com.yhs.livestreaming.global.auth.LoginSessionVerifier;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

/**
 * CH-T008·T011(단위): SEND마다 로그인 세션과 토큰 만료를 따로 검사한다(CH-D016 (1)~(3)). 서버가 핸드셰이크에서 검증한 인증 결과와
 * 그 details(G-D023)만 쓰고, 없거나 형식이 다르면 실패로 처리한다(fail-closed).
 */
class ChatSendAuthenticationCheckTest {

    private static final String SID = "sid-1";
    private static final Instant NOW = Instant.parse("2026-12-14T10:00:00Z");

    private LoginSessionStatus status = LoginSessionStatus.ACTIVE;
    private RuntimeException storeFailure;
    private final LoginSessionVerifier verifier = (sessionId, memberId) -> {
        if (storeFailure != null) {
            throw storeFailure;
        }
        return SID.equals(sessionId) && memberId == 42L ? status : LoginSessionStatus.MEMBER_MISMATCH;
    };
    private final ChatSendAuthenticationCheck check =
            new ChatSendAuthenticationCheck(verifier, Clock.fixed(NOW, ZoneOffset.UTC));

    private static Authentication member(Object details) {
        UsernamePasswordAuthenticationToken token = UsernamePasswordAuthenticationToken.authenticated(
                new AuthenticatedMember(42L, "USER", SID), null, List.of(new SimpleGrantedAuthority("ROLE_USER")));
        token.setDetails(details);
        return token;
    }

    @Test
    void activeSessionBeforeExpiryPasses() {
        assertThatCode(() -> check.verify(member(new AccessTokenExpiry(NOW.plusMillis(1))))).doesNotThrowAnyException();
    }

    @Test
    void expiryAtOrBeforeNowIsRejected() {
        assertRejected(member(new AccessTokenExpiry(NOW)), "AUTH_UNAUTHENTICATED");
        assertRejected(member(new AccessTokenExpiry(NOW.minusSeconds(1))), "AUTH_UNAUTHENTICATED");
    }

    @Test
    void revokedMissingOrForeignSessionIsRejected() {
        status = LoginSessionStatus.NOT_FOUND;
        assertRejected(member(new AccessTokenExpiry(NOW.plusSeconds(60))), "AUTH_UNAUTHENTICATED");

        status = LoginSessionStatus.MEMBER_MISMATCH;
        assertRejected(member(new AccessTokenExpiry(NOW.plusSeconds(60))), "AUTH_UNAUTHENTICATED");
    }

    @Test
    void missingOrUnexpectedDetailsFailClosed() {
        assertRejected(member(null), "AUTH_UNAUTHENTICATED");
        assertRejected(member(NOW.plusSeconds(60)), "AUTH_UNAUTHENTICATED");
    }

    @Test
    void anonymousOrMissingAuthenticationIsRejected() {
        assertRejected(null, "AUTH_UNAUTHENTICATED");
        assertRejected(new AnonymousAuthenticationToken("key", "anonymousUser",
                List.of(new SimpleGrantedAuthority("ROLE_ANONYMOUS"))), "AUTH_UNAUTHENTICATED");
    }

    @Test
    void principalOtherThanAuthenticatedMemberIsRejected() {
        UsernamePasswordAuthenticationToken other = UsernamePasswordAuthenticationToken.authenticated("someone", null,
                List.of(new SimpleGrantedAuthority("ROLE_USER")));
        other.setDetails(new AccessTokenExpiry(NOW.plusSeconds(60)));

        assertRejected(other, "AUTH_UNAUTHENTICATED");
    }

    @Test
    void sessionStoreFailurePropagatesAsUnavailable() {
        storeFailure = new LoginSessionStoreUnavailableException("redis down", null);

        assertThatThrownBy(() -> check.verify(member(new AccessTokenExpiry(NOW.plusSeconds(60)))))
                .isInstanceOf(LoginSessionStoreUnavailableException.class);
    }

    @Test
    void expiredTokenIsRejectedWithoutCallingSessionStore() {
        storeFailure = new LoginSessionStoreUnavailableException("must not be called", null);

        assertRejected(member(new AccessTokenExpiry(NOW)), "AUTH_UNAUTHENTICATED");
    }

    private void assertRejected(Authentication authentication, String code) {
        assertThatThrownBy(() -> check.verify(authentication))
                .isInstanceOfSatisfying(ChatStompRejectedException.class, ex -> org.assertj.core.api.Assertions
                        .assertThat(ex.code()).isEqualTo(code));
    }
}
