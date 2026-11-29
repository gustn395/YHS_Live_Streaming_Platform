package com.yhs.livestreaming.member.app.credential;

/**
 * 비밀번호 변경·재설정의 Redis 자격 처리 포트(MB-D035 ①, MB-D032). 구현은 Lua 한 번으로 확인을 모두 끝낸 뒤 쓴다: 세션 폐기 →
 * 색인 정리 → 그 회원의 OTP 포인터·Challenge 삭제 → 재설정 토큰 삭제. 확인이 실패하면 아무것도 쓰지 않는다. 호출자는 회원 행
 * 잠금 트랜잭션 안에서 부르고, 예외(Redis 장애·결과 미확인, 503)가 나면 그 트랜잭션을 롤백한다.
 */
public interface CredentialChangeStore {

    /** 변경: {@code keepSessionId} 세션이 있고 이 회원 것이며 현재 형식일 때만, 그 세션을 뺀 이 회원의 세션을 모두 폐기한다. */
    Result applyChange(long memberId, String keepSessionId);

    /** 재설정: {@code resetTokenHash}가 이 회원의 현재 재설정 토큰일 때만 그것을 소비하고 이 회원의 세션을 모두 폐기한다. */
    Result applyReset(long memberId, String resetTokenHash);

    enum Result {
        APPLIED,
        CURRENT_SESSION_MISSING,
        TOKEN_INVALID
    }
}
