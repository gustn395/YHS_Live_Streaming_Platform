package com.yhs.livestreaming.member.app.session;

/**
 * 회원 단위 인증 상태 정리 포트(MB-D038, MB-D039, MB-D032). 구현은 Lua 한 번으로 자료형 확인을 모두 끝낸 뒤 범위에 따라
 * 세션 폐기 → 색인 정리 → OTP 포인터·Challenge 삭제 → 재설정 토큰 삭제 순서로 쓴다(MB-D035 ⑤). 다른 회원의 세션·Challenge·
 * 재설정 토큰은 지우지 않는다. 저장소에 닿지 못하거나 결과를 확인하지 못하면
 * {@link com.yhs.livestreaming.global.auth.LoginSessionStoreUnavailableException}(503)을 던진다. 관리자 변경에서는 호출자가 회원
 * 행 잠금 트랜잭션 안에서 부르고 예외가 나면 롤백한다(MB-D037).
 */
public interface MemberAuthStateRevoker {

    void revoke(long memberId, Scope scope);

    /** 정리 범위. */
    enum Scope {
        /** 정지: 전체 로그인 세션 + OTP Challenge + 재설정 토큰 + 탈퇴 OTP(MB-D046 ②). */
        DISABLE,
        /** 정지 해제: 해제 시점에 남은 OTP Challenge + 재설정 토큰(세션은 정지 때 폐기됨, 복구 없음). */
        ENABLE,
        /** 역할 변경: 전체 로그인 세션. */
        ROLE,
        /** 모든 기기 로그아웃: 전체 로그인 세션 + OTP Challenge + 탈퇴 OTP(재설정 토큰 유지). */
        LOGOUT_ALL,
        /** 탈퇴: 전체 로그인 세션 + OTP Challenge + 재설정 토큰 + 탈퇴 OTP(MB-D045 ④). */
        WITHDRAW
    }
}
