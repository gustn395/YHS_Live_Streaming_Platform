package com.yhs.livestreaming.global.security.csrf;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.DefaultCsrfToken;

/**
 * 폼 숨김 필드 {@code _csrf}(XOR로 가린 토큰)의 변조 값은 예외가 아니라 "토큰 없음"으로 처리돼 403이 돼야 한다
 * (G-D021, BC-T044). Spring의 XOR 처리기는 XOR을 푼 바이트가 올바른 UTF-8이 아니면 {@code IllegalArgumentException}을
 * 던진다. 변조 값이 무작위로 그런 바이트를 만들 수 있어 결정적인 값으로 확인한다.
 */
class SpaCsrfTokenRequestHandlerTest {

    private final SpaCsrfTokenRequestHandler handler = new SpaCsrfTokenRequestHandler();
    private final CsrfToken token = new DefaultCsrfToken("X-XSRF-TOKEN", "_csrf", "ab");

    @Test
    void formValueThatUnmasksToInvalidUtf8IsTreatedAsMissing() {
        // 앞 2바이트(무작위 부분) 0, 뒤 2바이트 0xC3 0x28 → XOR 결과 0xC3 0x28은 올바른 UTF-8이 아니다
        String tampered = Base64.getUrlEncoder().encodeToString(new byte[] {0, 0, (byte) 0xC3, 0x28});
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/manage/x");
        request.setParameter("_csrf", tampered);

        assertThat(handler.resolveCsrfTokenValue(request, token)).isNull();
    }

    @Test
    void validMaskedFormValueIsUnmasked() {
        // 무작위 부분 0이면 XOR 결과는 원래 토큰 바이트다
        String masked = Base64.getUrlEncoder().encodeToString(new byte[] {0, 0, 'a', 'b'});
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/manage/x");
        request.setParameter("_csrf", masked);

        assertThat(handler.resolveCsrfTokenValue(request, token)).isEqualTo("ab");
    }

    @Test
    void spaHeaderValueIsComparedAsIs() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/x");
        request.addHeader("X-XSRF-TOKEN", "ab");

        assertThat(handler.resolveCsrfTokenValue(request, token)).isEqualTo("ab");
    }
}
