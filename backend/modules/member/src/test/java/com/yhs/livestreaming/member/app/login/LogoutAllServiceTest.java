package com.yhs.livestreaming.member.app.login;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.global.auth.AuthenticatedMember;
import com.yhs.livestreaming.global.auth.LoginSessionStoreUnavailableException;
import com.yhs.livestreaming.member.app.session.MemberAuthStateRevoker.Scope;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** MB-T096(서비스): 모든 기기 로그아웃은 요청한 회원의 LOGOUT_ALL 범위만 정리하고 저장소 오류는 그대로 전파한다(MB-D039). */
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
        service.logoutAll(new AuthenticatedMember(42L, "USER", "S".repeat(43)));

        assertThat(calls).containsExactly("42:" + Scope.LOGOUT_ALL);
    }

    @Test
    void storeFailureIsPropagated() {
        failure = new LoginSessionStoreUnavailableException("down", null);

        assertThatThrownBy(() -> service.logoutAll(new AuthenticatedMember(42L, "USER", "S".repeat(43))))
                .isSameAs(failure);
    }
}
