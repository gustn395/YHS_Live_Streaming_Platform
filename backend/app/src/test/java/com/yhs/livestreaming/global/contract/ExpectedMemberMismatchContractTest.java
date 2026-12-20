package com.yhs.livestreaming.global.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.broadcast.app.BroadcastErrorCode;
import com.yhs.livestreaming.comment.app.CommentErrorCode;
import com.yhs.livestreaming.member.app.MemberErrorCode;
import org.junit.jupiter.api.Test;

/**
 * GL-T028(G-D026 (5)): 예상 memberId 불일치 오류는 모듈마다 따로 두지만 HTTP 상태(409)와 코드 문자열이 같다. 모듈끼리 서로의 Enum을
 * 참조하지 않으므로 모든 모듈을 보는 app 테스트가 계약을 묶는다. 사용자 문구(detail)는 G-D026이 같게 하라고 정하지 않았으므로 묶지
 * 않는다. 실제 HTTP 응답(ProblemDetail 형식·409·code·상태 변경 0건)은 각 API의 통합 테스트가 본다:
 * 전체 세션 폐기·탈퇴(LogoutAllApiIntegrationTest·WithdrawalApiIntegrationTest), 닉네임 변경(MemberProfileApiIntegrationTest),
 * 댓글 작성(CommentCreateApiIntegrationTest), 방송 생성(BroadcastApiIntegrationTest·ManageBroadcastSecurityIntegrationTest).
 */
class ExpectedMemberMismatchContractTest {

    @Test
    void everyModuleUsesTheSameStatusAndCode() {
        MemberErrorCode member = MemberErrorCode.EXPECTED_MEMBER_MISMATCH;
        CommentErrorCode comment = CommentErrorCode.EXPECTED_MEMBER_MISMATCH;
        BroadcastErrorCode broadcast = BroadcastErrorCode.EXPECTED_MEMBER_MISMATCH;

        assertThat(member.status().value()).isEqualTo(409);
        assertThat(member.code()).isEqualTo("MEMBER_EXPECTED_MEMBER_MISMATCH");
        assertThat(comment.status()).isEqualTo(member.status());
        assertThat(broadcast.status()).isEqualTo(member.status());
        assertThat(comment.code()).isEqualTo(member.code());
        assertThat(broadcast.code()).isEqualTo(member.code());
    }
}
