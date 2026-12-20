package com.yhs.livestreaming.broadcast.app;

import com.yhs.livestreaming.global.error.BusinessException;

/**
 * 방송 생성의 예상 memberId 일치 검증(BC-D077, G-D026). 화면이 확인한 회원과 인증 주체가 같은지만 본다. 소유자는 계속 인증 주체이고,
 * 회원 ACTIVE 판정(BC-D068)을 대신하지 않는다. 서비스가 최종 판정을 보장하고, 관리 화면은 입력 검증보다 먼저 같은 판정을 쓴다.
 */
public final class ExpectedMemberCheck {

    private ExpectedMemberCheck() {
    }

    public static void require(long authenticatedMemberId, long expectedMemberId) {
        if (authenticatedMemberId != expectedMemberId) {
            throw new BusinessException(BroadcastErrorCode.EXPECTED_MEMBER_MISMATCH,
                    BroadcastErrorCode.EXPECTED_MEMBER_MISMATCH.detail());
        }
    }

    /** 이 예외가 예상 memberId 불일치인지. 관리 화면은 이 경우만 따로 그린다(BC-D077 (2)). */
    public static boolean isMismatch(BusinessException ex) {
        return ex.errorCode() == BroadcastErrorCode.EXPECTED_MEMBER_MISMATCH;
    }
}
