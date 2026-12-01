package com.yhs.livestreaming.member.app;

import com.yhs.livestreaming.global.auth.AuthenticatedMember;
import com.yhs.livestreaming.global.error.BusinessException;

/**
 * 예상 memberId 일치 검증(MB-D048). 화면이 확인한 회원과 요청 쿠키가 증명하는 인증 주체가 같은지만 본다. 대상 회원을 고르는 데
 * 쓰지 않는다. 호출하는 서비스는 업무상 부수 효과(조회 뒤 세션 폐기, 카운터, OTP, 메일, Redis·DB 변경)보다 먼저 부른다.
 */
public final class ExpectedMemberCheck {

    private ExpectedMemberCheck() {
    }

    public static void require(AuthenticatedMember me, long expectedMemberId) {
        if (me.memberId() != expectedMemberId) {
            throw new BusinessException(MemberErrorCode.EXPECTED_MEMBER_MISMATCH,
                    MemberErrorCode.EXPECTED_MEMBER_MISMATCH.detail());
        }
    }
}
