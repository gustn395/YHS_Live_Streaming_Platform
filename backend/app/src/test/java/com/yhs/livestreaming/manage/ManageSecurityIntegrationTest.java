package com.yhs.livestreaming.manage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static testsupport.TestAuthentications.member;

import com.yhs.livestreaming.global.auth.AuthCookieNames;
import com.yhs.livestreaming.global.security.jwt.JwtAccessTokenService;
import com.yhs.livestreaming.global.security.jwt.JwtProperties;
import jakarta.servlet.http.Cookie;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import testsupport.AppIntegrationTest;
import testsupport.ManageTestEndpoints;
import testsupport.RealCsrf;
import testsupport.SecurityTestEndpoints;

/**
 * 관리 화면(JSP) 경로의 보안 처리를 실제 운영 SecurityFilterChain에서 확인한다(G-D021, BC-D035~BC-D037).
 * MockMvc는 JSP를 렌더링하지 않으므로 오류 화면은 forward 대상과 상태 코드로 확인하고, 실제 렌더링은
 * {@code ManageRenderingIntegrationTest}가 본다. 테스트 ID: BC-T043~BC-T046.
 */
@SpringBootTest
@AutoConfigureMockMvc
@AppIntegrationTest
@Import({ManageTestEndpoints.class, SecurityTestEndpoints.class})
class ManageSecurityIntegrationTest {

    private static final String ERROR_VIEW = "/WEB-INF/views/error/manage-error.jsp";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtProperties jwtProperties;

    // --- BC-T043 미인증 흐름 ---

    @Test
    void anonymousGetIsRedirectedToLoginWithTheOriginalPath() throws Exception {
        MvcResult result = mockMvc.perform(get("/manage"))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", "/login?from=%2Fmanage"))
                .andReturn();

        assertNoSession(result);
    }

    @Test
    void anonymousGetKeepsPathAndQueryInFrom() throws Exception {
        mockMvc.perform(get("/manage/broadcasts?page=2&sort=new"))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", "/login?from=%2Fmanage%2Fbroadcasts%3Fpage%3D2%26sort%3Dnew"));
    }

    @Test
    void expiredAccessTokenFollowsTheAnonymousFlow() throws Exception {
        Instant issuedAt = Instant.now().minus(Duration.ofHours(1));
        JwtAccessTokenService pastIssuer = new JwtAccessTokenService(jwtProperties, Set.of("USER"),
                Clock.fixed(issuedAt, ZoneOffset.UTC));
        String expired = pastIssuer.issue(42L, "USER", "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789-_AbCdE",
                issuedAt.plus(Duration.ofDays(7))).value();

        mockMvc.perform(get("/manage").cookie(new Cookie(AuthCookieNames.ACCESS_TOKEN, expired)))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", "/login?from=%2Fmanage"));
        mockMvc.perform(get("/manage").cookie(new Cookie(AuthCookieNames.ACCESS_TOKEN, "forged.token.value")))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", "/login?from=%2Fmanage"));
    }

    @Test
    void anonymousNonGetWithValidCsrfIsSeeOtherToManageHomeWithoutResubmission() throws Exception {
        String csrf = RealCsrf.issue(mockMvc);

        MvcResult result = mockMvc.perform(post("/manage/__test/form").with(RealCsrf.token(csrf))
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED).param("title", "입력"))
                .andExpect(status().isSeeOther())
                .andExpect(header().string("Location", "/login?from=%2Fmanage"))
                .andReturn();

        assertNoSession(result);
    }

    @Test
    void pathsThatOnlyShareThePrefixAreNotManagePaths() throws Exception {
        for (String path : new String[] {"/management", "/manage-other", "/managex/a"}) {
            mockMvc.perform(get(path))
                    .andExpect(status().isUnauthorized())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.code").value("AUTH_UNAUTHENTICATED"));
        }
    }

    @Test
    void restPathsKeepProblemDetail401() throws Exception {
        mockMvc.perform(get("/api/v1/broadcasts/me").accept(MediaType.TEXT_HTML))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("AUTH_UNAUTHENTICATED"));
    }

    @Test
    void redirectDoesNotIssueAuthCookies() throws Exception {
        MockHttpServletResponse response = mockMvc.perform(get("/manage")).andReturn().getResponse();

        assertThat(response.getHeaders("Set-Cookie")).noneMatch(value -> value.startsWith("__"));
    }

    // --- BC-T044 폼 CSRF ---

    @Test
    void nonGetWithoutCsrfIsForbiddenHtmlRegardlessOfAuthentication() throws Exception {
        mockMvc.perform(post("/manage/__test/form").contentType(MediaType.APPLICATION_FORM_URLENCODED))
                .andExpect(status().isForbidden())
                .andExpect(forwardedUrl(ERROR_VIEW));
        mockMvc.perform(post("/manage/__test/form").with(member(42L))
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED))
                .andExpect(status().isForbidden())
                .andExpect(forwardedUrl(ERROR_VIEW));
    }

    @Test
    void formFieldWithRenderedTokenPassesAndRedirectsWithSeeOther() throws Exception {
        String cookie = RealCsrf.issue(mockMvc);
        String masked = renderedToken(cookie);

        MvcResult result = mockMvc.perform(post("/manage/__test/form").with(member(42L))
                        .cookie(new Cookie(RealCsrf.COOKIE, cookie))
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED).param("_csrf", masked))
                .andExpect(status().isSeeOther())
                .andExpect(header().string("Location", "/manage?result=" + ManageTestEndpoints.SAVED_RESULT))
                .andReturn();

        assertThat(masked).isNotEqualTo(cookie);
        assertThat(result.getResponse().getHeaders("Set-Cookie"))
                .noneMatch(value -> value.startsWith(RealCsrf.COOKIE + "="));
        assertNoSession(result);
    }

    @Test
    void tamperedFormTokenIsForbidden() throws Exception {
        String cookie = RealCsrf.issue(mockMvc);
        String masked = renderedToken(cookie);
        String tampered = (masked.charAt(0) == 'A' ? 'B' : 'A') + masked.substring(1);

        mockMvc.perform(post("/manage/__test/form").with(member(42L))
                        .cookie(new Cookie(RealCsrf.COOKIE, cookie))
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED).param("_csrf", tampered))
                .andExpect(status().isForbidden())
                .andExpect(forwardedUrl(ERROR_VIEW));
        // XOR을 풀면 올바르지 않은 UTF-8(0xC3 0x28)이 되는 변조 값도 예외가 아니라 403이다
        mockMvc.perform(post("/manage/__test/form").with(member(42L))
                        .cookie(new Cookie(RealCsrf.COOKIE, cookie))
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED).param("_csrf", invalidUtf8(masked)))
                .andExpect(status().isForbidden())
                .andExpect(forwardedUrl(ERROR_VIEW));
    }

    private static String invalidUtf8(String masked) {
        byte[] bytes = java.util.Base64.getUrlDecoder().decode(masked);
        int half = bytes.length / 2;
        bytes[half] = (byte) (bytes[0] ^ 0xC3);
        bytes[half + 1] = (byte) (bytes[1] ^ 0x28);
        return java.util.Base64.getUrlEncoder().encodeToString(bytes);
    }

    @Test
    void spaHeaderCsrfStillWorksOnRestPaths() throws Exception {
        String csrf = RealCsrf.issue(mockMvc);

        mockMvc.perform(post("/test/protected/echo").with(member(42L)).with(RealCsrf.token(csrf))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"x\"}"))
                .andExpect(status().isOk());
    }

    // --- BC-T045·BC-T046 오류 화면 ---

    @Test
    void unmappedManagePathIsNotFoundHtml() throws Exception {
        mockMvc.perform(get("/manage/does-not-exist").with(member(42L)))
                .andExpect(status().isNotFound())
                .andExpect(forwardedUrl(ERROR_VIEW));
    }

    @Test
    void controllerFailureOnManagePathIsInternalServerErrorHtml() throws Exception {
        mockMvc.perform(get("/manage/__test/boom").with(member(42L)))
                .andExpect(status().isInternalServerError())
                .andExpect(forwardedUrl(ERROR_VIEW));
    }

    @Test
    void accessDeniedInManageControllerIsForbiddenHtml() throws Exception {
        mockMvc.perform(get("/manage/__test/denied").with(member(42L)))
                .andExpect(status().isForbidden())
                .andExpect(forwardedUrl(ERROR_VIEW));
    }

    @Test
    void manageErrorHandlingDoesNotInterceptRestErrors() throws Exception {
        mockMvc.perform(get("/test/protected/manage-rest-boom").with(member(42L)))
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("COMMON_INTERNAL_ERROR"));
        mockMvc.perform(get("/api/v1/no-such-endpoint").with(member(42L)))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        mockMvc.perform(get("/test/protected/forbidden").with(member(42L)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_ACCESS_DENIED"));
    }

    @Test
    void manageHomeRendersTheHomeViewForMembers() throws Exception {
        MvcResult result = mockMvc.perform(get("/manage").with(member(42L)))
                .andExpect(status().isOk())
                .andExpect(forwardedUrl("/WEB-INF/views/manage/home.jsp"))
                .andReturn();

        assertNoSession(result);
    }

    /** JSP가 렌더링할 값(요청 속성 {@code _csrf}, XOR로 가린 토큰)을 GET 응답의 요청 속성에서 꺼낸다. */
    private String renderedToken(String cookie) throws Exception {
        MvcResult page = mockMvc.perform(get("/manage").with(member(42L)).cookie(new Cookie(RealCsrf.COOKIE, cookie)))
                .andExpect(status().isOk())
                .andReturn();
        CsrfToken token = (CsrfToken) page.getRequest().getAttribute("_csrf");
        assertThat(token).isNotNull();
        assertThat(token.getParameterName()).isEqualTo("_csrf");
        return token.getToken();
    }

    private static void assertNoSession(MvcResult result) {
        assertThat(result.getRequest().getSession(false)).isNull();
        assertThat(result.getResponse().getHeaders("Set-Cookie")).noneMatch(value -> value.startsWith("JSESSIONID"));
    }
}
