package com.yhs.livestreaming.member.app.login;

import com.yhs.livestreaming.global.auth.AuthenticatedMember;

/**
 * OTP 로그인 완료 요청에 실려 온 이전 로그인 세션의 증거(MB-D041 ①).
 *
 * @param access       보안 필터가 JWT 전체 검증과 Redis 세션 소유자 확인을 통과시킨 인증 주체(없으면 null)
 * @param refreshToken 요청의 Refresh 쿠키 원문(없으면 null). 로그·toString에 남기지 않는다
 */
public record PreviousSession(AuthenticatedMember access, String refreshToken) {

    public static final PreviousSession NONE = new PreviousSession(null, null);

    @Override
    public String toString() {
        return "PreviousSession[access=" + (access == null ? "none" : "present") + ", refreshToken="
                + (refreshToken == null ? "none" : "****") + "]";
    }
}
