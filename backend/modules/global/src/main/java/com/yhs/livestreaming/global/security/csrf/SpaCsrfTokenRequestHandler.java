package com.yhs.livestreaming.global.security.csrf;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.function.Supplier;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.csrf.CsrfTokenRequestHandler;
import org.springframework.security.web.csrf.XorCsrfTokenRequestAttributeHandler;
import org.springframework.util.StringUtils;

/**
 * SPA용 CSRF 토큰 처리기(G-D014). Spring Security 6.5 공식 문서 "Single-Page Applications" 구성을 따른다.
 * <ul>
 *     <li>요청 속성으로 노출하는 토큰(서버가 렌더링하는 값)은 XOR로 가려 BREACH 공격에 대응한다.</li>
 *     <li>SPA가 {@code XSRF-TOKEN} 쿠키 원문을 {@code X-XSRF-TOKEN} 헤더로 보내면 원문 그대로 비교한다.</li>
 * </ul>
 * 문서 예시는 {@link #handle}에서 지연 토큰을 매 요청 로드해 쿠키를 내보내지만, 이 프로젝트는 초기 토큰을 전용
 * {@code GET /api/v1/auth/csrf}로만 발급하므로(G-D014, BE-03 3라운드 Q4) 매 요청 로드는 하지 않는다.
 * Spring Security 7의 {@code csrf.spa()}는 쓰지 않는다(Boot 3.5 / Security 6.5 호환 API 우선).
 */
public final class SpaCsrfTokenRequestHandler implements CsrfTokenRequestHandler {

    private final CsrfTokenRequestHandler plain = new CsrfTokenRequestAttributeHandler();
    private final CsrfTokenRequestHandler xor = new XorCsrfTokenRequestAttributeHandler();

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response, Supplier<CsrfToken> csrfToken) {
        xor.handle(request, response, csrfToken);
    }

    /**
     * 헤더가 있으면 원문 비교, 없으면 폼 숨김 필드 {@code _csrf}의 XOR 값을 푼다(G-D021). Spring의 XOR 처리기는 XOR을 푼
     * 바이트가 올바른 UTF-8이 아니면 {@code IllegalArgumentException}을 던지는데, 변조 값이 무작위로 그런 바이트를 만들 수
     * 있다. 이때는 토큰이 없는 것으로 보고 {@code null}을 돌려 다른 변조 값과 같이 403이 되게 한다.
     */
    @Override
    public String resolveCsrfTokenValue(HttpServletRequest request, CsrfToken csrfToken) {
        String headerValue = request.getHeader(csrfToken.getHeaderName());
        if (StringUtils.hasText(headerValue)) {
            return plain.resolveCsrfTokenValue(request, csrfToken);
        }
        try {
            return xor.resolveCsrfTokenValue(request, csrfToken);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
