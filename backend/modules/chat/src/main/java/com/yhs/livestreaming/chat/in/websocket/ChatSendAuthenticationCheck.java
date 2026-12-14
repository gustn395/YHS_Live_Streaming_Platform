package com.yhs.livestreaming.chat.in.websocket;

import com.yhs.livestreaming.global.auth.AccessTokenExpiry;
import com.yhs.livestreaming.global.auth.AuthenticatedMember;
import com.yhs.livestreaming.global.auth.LoginSessionStatus;
import com.yhs.livestreaming.global.auth.LoginSessionVerifier;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import java.time.Clock;
import org.springframework.security.core.Authentication;

/**
 * SEND마다 하는 재검증(CH-D016 (1)~(3)). 핸드셰이크에서 서버가 검증한 인증 결과(principal {@link AuthenticatedMember})와 그
 * details({@link AccessTokenExpiry}, G-D023)만 쓴다. 토큰 만료(현재 시각 ≥ 만료 시각)와 로그인 세션(폐기·없음·회원 불일치)을 따로
 * 검사하고, 인증 결과·details가 없거나 형식이 다르면 실패로 처리한다(fail-closed). 세션 저장소 장애는
 * {@link com.yhs.livestreaming.global.auth.LoginSessionStoreUnavailableException}을 그대로 올린다.
 */
class ChatSendAuthenticationCheck {

    private final LoginSessionVerifier sessions;
    private final Clock clock;

    ChatSendAuthenticationCheck(LoginSessionVerifier sessions, Clock clock) {
        this.sessions = sessions;
        this.clock = clock;
    }

    void verify(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof AuthenticatedMember member)
                || !(authentication.getDetails() instanceof AccessTokenExpiry expiry)) {
            throw unauthenticated();
        }
        if (!clock.instant().isBefore(expiry.expiresAt())) {
            throw unauthenticated();
        }
        if (sessions.verify(member.sessionId(), member.memberId()) != LoginSessionStatus.ACTIVE) {
            throw unauthenticated();
        }
    }

    private static ChatStompRejectedException unauthenticated() {
        return new ChatStompRejectedException(CommonErrorCode.UNAUTHENTICATED);
    }
}
