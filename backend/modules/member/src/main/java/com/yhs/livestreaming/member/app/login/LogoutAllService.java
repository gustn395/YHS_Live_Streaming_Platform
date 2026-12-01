package com.yhs.livestreaming.member.app.login;

import com.yhs.livestreaming.global.auth.AuthenticatedMember;
import com.yhs.livestreaming.member.app.ExpectedMemberCheck;
import com.yhs.livestreaming.member.app.session.MemberAuthStateRevoker;
import com.yhs.livestreaming.member.app.session.MemberAuthStateRevoker.Scope;

/**
 * 모든 기기 로그아웃(MB-W18, MB-D039). 요청한 회원의 현재 세션을 포함한 모든 로그인 세션과 OTP 포인터·Challenge를 Lua 한 번으로
 * 폐기하고 재설정 토큰은 남긴다. DB는 바꾸지 않는다. 저장소 오류는 그대로 전파한다(503, 호출자는 쿠키·CSRF 토큰을 유지한다).
 * 이미 OTP를 통과해 완료 단계에 들어간 로그인과, 이 호출 뒤에 발급되는 Challenge는 막지 않는다(MB-D039 잔존 위험 d·e).
 */
public class LogoutAllService {

    private final MemberAuthStateRevoker revoker;

    public LogoutAllService(MemberAuthStateRevoker revoker) {
        this.revoker = revoker;
    }

    /** 예상 memberId가 인증 주체와 다르면 아무것도 폐기하지 않고 409로 끝낸다(MB-D048). */
    public void logoutAll(AuthenticatedMember me, long expectedMemberId) {
        ExpectedMemberCheck.require(me, expectedMemberId);
        revoker.revoke(me.memberId(), Scope.LOGOUT_ALL);
    }
}
