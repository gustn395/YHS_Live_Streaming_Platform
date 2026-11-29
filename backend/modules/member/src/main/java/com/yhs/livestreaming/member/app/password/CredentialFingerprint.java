package com.yhs.livestreaming.member.app.password;

import com.yhs.livestreaming.member.app.session.RandomTokens;

/**
 * 자격 지문(MB-D035 ②): 로그인 1차 인증에서 검증한 비밀번호 해시를 가리키는 값. 로그인을 마칠 때 그 사이 비밀번호가 바뀌었는지
 * 판정한다. 저장된 해시 문자열(알고리즘·Salt·키 ID 포함)의 SHA-256 hex라 해시 자체를 Redis에 두지 않는다. 비밀번호가 없는
 * 회원(GOOGLE)은 빈 문자열이다.
 */
public final class CredentialFingerprint {

    private CredentialFingerprint() {
    }

    public static String of(String passwordHash) {
        if (passwordHash == null || passwordHash.isEmpty()) {
            return "";
        }
        return RandomTokens.sha256Hex(passwordHash);
    }
}
