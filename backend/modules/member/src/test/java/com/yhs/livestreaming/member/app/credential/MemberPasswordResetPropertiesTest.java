package com.yhs.livestreaming.member.app.credential;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** MB-D034 ②: 재설정 링크의 Frontend 출처는 기본값 없는 환경변수이고, 형식이 틀리면 기동에 실패한다. */
class MemberPasswordResetPropertiesTest {

    @Test
    void acceptsHttpsOriginOrLoopbackHttpAndBuildsAFragmentLink() {
        assertThat(new MemberPasswordResetProperties("https://app.example.com").linkFor("abc"))
                .isEqualTo("https://app.example.com/password-reset#token=abc");
        assertThat(new MemberPasswordResetProperties("http://localhost:5173").linkFor("abc"))
                .isEqualTo("http://localhost:5173/password-reset#token=abc");
        assertThat(new MemberPasswordResetProperties("https://app.example.com:65535").linkFor("abc"))
                .isEqualTo("https://app.example.com:65535/password-reset#token=abc");
    }

    @Test
    void rejectsExplicitPortsOutsideOneTo65535() { // PR #37 CodeRabbit: URI는 포트 범위를 검사하지 않는다
        for (String bad : new String[] {"https://app.example.com:65536", "https://app.example.com:70000",
                "http://localhost:0"}) {
            assertThatThrownBy(() -> new MemberPasswordResetProperties(bad))
                    .as(bad).isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("MEMBER_PASSWORD_RESET_LINK_BASE_URL");
        }
    }

    @Test
    void rejectsMissingPathQueryOrInsecureOrigins() {
        for (String bad : new String[] {null, " ", "app.example.com", "https://app.example.com/base",
                "https://app.example.com?x=1", "http://app.example.com", "ftp://app.example.com"}) {
            assertThatThrownBy(() -> new MemberPasswordResetProperties(bad))
                    .as(String.valueOf(bad)).isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("MEMBER_PASSWORD_RESET_LINK_BASE_URL");
        }
    }
}
