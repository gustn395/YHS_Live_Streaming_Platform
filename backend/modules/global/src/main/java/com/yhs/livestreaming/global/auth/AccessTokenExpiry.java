package com.yhs.livestreaming.global.auth;

import java.time.Instant;

/**
 * 인증 결과의 details: global 인증 필터가 검증한 Access Token의 만료 시각(G-D023, G-D006 보완).
 * 만료 시각만 담는다. 원본 JWT·쿠키 값·다른 클레임은 담지 않는다. 인증 뒤 오래 유지되는 연결(예: chat WebSocket)이
 * 토큰 만료 뒤의 동작을 막을 때 쓴다. 쓰는 쪽은 인증된 요청에 이 값이 없거나 타입이 다르면 실패로 처리한다(fail-closed).
 *
 * @param expiresAt 검증한 토큰의 만료 시각(JWT {@code exp})
 */
public record AccessTokenExpiry(Instant expiresAt) {

    public AccessTokenExpiry {
        if (expiresAt == null) {
            throw new IllegalArgumentException("expiresAt이 비어 있다");
        }
    }
}
