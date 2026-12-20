package com.yhs.livestreaming.member;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.yhs.livestreaming.global.auth.AuthCookieNames;
import com.yhs.livestreaming.member.in.MemberAuthCookies;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import testsupport.AppIntegrationTest;
import testsupport.CapturingOtpMailSender;
import testsupport.RealCsrf;

/**
 * MB-T072~MB-T074·MB-T081(통합): 비밀번호 변경 API(MB-D033, MB-D035). 실제 로그인(비밀번호 → OTP)으로 받은 쿠키, 실제 보안
 * 체인·PostgreSQL·Redis를 쓴다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@AppIntegrationTest
class PasswordChangeApiIntegrationTest {

    private static final String PASSWORD = "correct horse battery staple";
    private static final String NEW_PASSWORD = "a brand new secret 9";
    private static final String CHANGE = "/api/v1/members/me/password";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private CapturingOtpMailSender mail;

    private String csrfToken;

    /** 로그인을 마친 브라우저 한 개의 쿠키 상태. */
    record Browser(Cookie access, Cookie refresh, String csrf) {
    }

    @BeforeEach
    void issueCsrf() throws Exception {
        csrfToken = RealCsrf.issue(mockMvc);
    }

    @AfterEach
    void cleanUp() {
        mail.reset();
        jdbc.update("DELETE FROM member_oauth_accounts");
        jdbc.update("DELETE FROM members");
        redis.delete(redis.keys("*"));
    }

    @Test
    void changeKeepsThisBrowserAndLogsOutOtherBrowsers() throws Exception { // MB-T072
        signup("tester01");
        Browser here = login("tester01", PASSWORD);
        Browser other = login("tester01", PASSWORD);

        MockHttpServletResponse response = change(here, PASSWORD, NEW_PASSWORD)
                .andExpect(status().isNoContent()).andReturn().getResponse();

        assertThat(response.getHeaders("Set-Cookie")).noneMatch(c -> c.startsWith(AuthCookieNames.ACCESS_TOKEN + "="));
        mockMvc.perform(get("/api/v1/members/me").cookie(here.access())).andExpect(status().isOk());
        // PR #37 CodeRabbit: 남긴 세션은 Refresh까지 계속 쓸 수 있다(MB-D033)
        mockMvc.perform(post("/api/v1/auth/refresh").with(RealCsrf.token(csrfToken)).cookie(here.refresh()))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/members/me").cookie(other.access())).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/auth/refresh").with(RealCsrf.token(csrfToken)).cookie(other.refresh()))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(loginRequest("tester01", PASSWORD)).andExpect(status().isUnauthorized());
        clearOtpInterval();
        mockMvc.perform(loginRequest("tester01", NEW_PASSWORD)).andExpect(status().isOk());
    }

    @Test
    void wrongCurrentPasswordIsBadRequestAndKeepsTheSession() throws Exception { // MB-T073
        signup("tester01");
        Browser here = login("tester01", PASSWORD);

        change(here, "not the password!", NEW_PASSWORD)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEMBER_CURRENT_PASSWORD_MISMATCH"));

        mockMvc.perform(get("/api/v1/members/me").cookie(here.access())).andExpect(status().isOk());
    }

    @Test
    void newPasswordPolicyViolationIsAFieldError() throws Exception { // MB-T073
        signup("tester01");
        Browser here = login("tester01", PASSWORD);

        change(here, PASSWORD, "short")
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)) // RF-02 F04 형식 유지
                .andExpect(jsonPath("$.code").value("COMMON_INVALID_INPUT"))
                .andExpect(jsonPath("$.errors[0].field").value("newPassword"));
    }

    @Test
    void anonymousOrMissingCsrfIsRejected() throws Exception { // MB-T073
        signup("tester01");
        Browser here = login("tester01", PASSWORD);

        mockMvc.perform(put(CHANGE).with(RealCsrf.token(csrfToken)).contentType(MediaType.APPLICATION_JSON)
                        .content(body(PASSWORD, NEW_PASSWORD)))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(put(CHANGE).cookie(here.access()).contentType(MediaType.APPLICATION_JSON)
                        .content(body(PASSWORD, NEW_PASSWORD)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_CSRF_INVALID"));
    }

    @Test
    void tenthWrongCurrentPasswordIsTooManyRequests() throws Exception { // MB-T074
        signup("tester01");
        Browser here = login("tester01", PASSWORD);
        for (int i = 0; i < 9; i++) {
            change(here, "not the password!", NEW_PASSWORD).andExpect(status().isBadRequest());
        }

        change(here, "not the password!", NEW_PASSWORD)
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.code").value("MEMBER_PASSWORD_CHANGE_TEMPORARILY_BLOCKED"));
        change(here, PASSWORD, NEW_PASSWORD).andExpect(status().isTooManyRequests()); // 차단 중에는 확인하지 않음
    }

    @Test
    void loginStartedBeforeTheChangeCannotFinish() throws Exception { // MB-T081
        signup("tester01");
        Browser here = login("tester01", PASSWORD);
        clearOtpInterval();
        MockHttpServletResponse pending = mockMvc.perform(loginRequest("tester01", PASSWORD))
                .andExpect(status().isOk()).andReturn().getResponse();
        Cookie challenge = cookie(pending, MemberAuthCookies.OTP_CHALLENGE);
        String code = mail.lastCodeFor("tester01@example.com");

        change(here, PASSWORD, NEW_PASSWORD).andExpect(status().isNoContent());

        MockHttpServletResponse verified = mockMvc.perform(post("/api/v1/auth/otp/verify")
                        .with(RealCsrf.token(csrfToken)).cookie(challenge).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + code + "\"}"))
                .andExpect(status().isUnauthorized()).andReturn().getResponse();
        assertThat(verified.getCookie(AuthCookieNames.ACCESS_TOKEN)).isNull();
    }

    private org.springframework.test.web.servlet.ResultActions change(Browser browser, String current, String next)
            throws Exception {
        return mockMvc.perform(put(CHANGE).with(RealCsrf.token(browser.csrf())).cookie(browser.access())
                .contentType(MediaType.APPLICATION_JSON).content(body(current, next)));
    }

    private static String body(String current, String next) {
        return "{\"currentPassword\":\"" + current + "\",\"newPassword\":\"" + next + "\"}";
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder loginRequest(String username,
                                                                                                 String password) {
        return post("/api/v1/auth/login").with(RealCsrf.token(csrfToken)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}");
    }

    private void signup(String username) throws Exception {
        String body = """
                {"username":"%s","password":"%s","passwordConfirm":"%s","email":"%s@example.com","nickname":"테스터"}
                """.formatted(username, PASSWORD, PASSWORD, username);
        mockMvc.perform(post("/api/v1/auth/signup").with(RealCsrf.token(csrfToken))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated());
    }

    private Browser login(String username, String password) throws Exception {
        clearOtpInterval();
        MockHttpServletResponse login = mockMvc.perform(loginRequest(username, password))
                .andExpect(status().isOk()).andReturn().getResponse();
        Cookie challenge = cookie(login, MemberAuthCookies.OTP_CHALLENGE);
        MockHttpServletResponse verified = mockMvc.perform(post("/api/v1/auth/otp/verify")
                        .with(RealCsrf.token(csrfToken)).cookie(challenge).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + mail.lastCodeFor(username + "@example.com") + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse();
        return new Browser(cookie(verified, AuthCookieNames.ACCESS_TOKEN),
                cookie(verified, MemberAuthCookies.REFRESH_TOKEN), cookie(verified, RealCsrf.COOKIE).getValue());
    }

    /** 같은 회원의 연속 로그인은 OTP 발급 간격(60초)에 걸리므로 간격 키만 지운다(다른 제한은 그대로). */
    private void clearOtpInterval() {
        redis.delete(redis.keys("auth:otp:member:*:last-issued"));
    }

    private static Cookie cookie(MockHttpServletResponse response, String name) {
        Cookie cookie = response.getCookie(name);
        assertThat(cookie).as("쿠키 " + name).isNotNull();
        return new Cookie(cookie.getName(), cookie.getValue());
    }
}
