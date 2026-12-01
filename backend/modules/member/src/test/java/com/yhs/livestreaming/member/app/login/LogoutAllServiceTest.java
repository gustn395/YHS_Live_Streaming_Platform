package com.yhs.livestreaming.member.app.login;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.global.auth.AuthenticatedMember;
import com.yhs.livestreaming.global.auth.LoginSessionStoreUnavailableException;
import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.member.app.MemberErrorCode;
import com.yhs.livestreaming.member.app.session.MemberAuthStateRevoker.Scope;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * MB-T096(서비스): 모든 기기 로그아웃은 요청한 회원의 LOGOUT_ALL 범위만 정리하고 저장소 오류는 그대로 전파한다(MB-D039).
 * MB-T129(서비스): 예상 memberId가 다르면 아무것도 정리하지 않는다(MB-D048).
 */
class LogoutAllServiceTest {

    private final List<String> calls = new ArrayList<>();
    private RuntimeException failure;
    private final LogoutAllService service = new LogoutAllService((memberId, scope) -> {
        calls.add(memberId + ":" + scope);
        if (failure != null) {
            throw failure;
        }
    });

    @Test
    void revokesEverySessionAndChallengeOfTheRequester() {
        service.logoutAll(new AuthenticatedMember(42L, "USER", "S".repeat(43)), 42L);

        assertThat(calls).containsExactly("42:" + Scope.LOGOUT_ALL);
    }

    @Test
    void storeFailureIsPropagated() {
        failure = new LoginSessionStoreUnavailableException("down", null);

        assertThatThrownBy(() -> service.logoutAll(new AuthenticatedMember(42L, "USER", "S".repeat(43)), 42L))
                .isSameAs(failure);
    }

    @Test
    void mismatchedExpectedMemberRevokesNothing() { // MB-T129, MB-D048 ③
        assertThatThrownBy(() -> service.logoutAll(new AuthenticatedMember(42L, "USER", "S".repeat(43)), 7L))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(MemberErrorCode.EXPECTED_MEMBER_MISMATCH));

        assertThat(calls).isEmpty();
    }
}
