package com.yhs.livestreaming.member.app.credential;

import java.util.OptionalLong;

/**
 * 재설정 토큰 저장소(MB-D034 ②). 토큰 원문은 저장하지 않고 SHA-256 hex만 회원 ID와 30분 저장한다. 회원당 유효한 토큰은 하나다.
 * 소비(확정)는 {@link CredentialChangeStore#applyReset}이 원자적으로 한다.
 */
public interface PasswordResetTokenStore {

    /** 회원 단위 제한(60초 간격·1시간 5회·24시간 20회) 안이면 새 토큰을 저장하고 이전 토큰을 지운다. */
    IssueResult issue(long memberId, String tokenHash);

    /** 그 해시가 회원의 현재 토큰이면 회원 ID. 조회만 하고 소비하지 않는다. */
    OptionalLong findMember(String tokenHash);

    /** 토큰과(가리키고 있으면) 회원 포인터를 지운다. 확정 대상 회원이 ACTIVE LOCAL이 아닐 때 쓴다. */
    void discard(String tokenHash);

    enum IssueResult {
        ISSUED,
        LIMITED
    }
}
