package com.yhs.livestreaming.member;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.yhs.livestreaming.global.auth.AuthCookieNames;
import com.yhs.livestreaming.member.in.MemberAuthCookies;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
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
import org.springframework.test.web.servlet.ResultActions;
import testsupport.AppIntegrationTest;
import testsupport.CapturingOtpMailSender;
import testsupport.CapturingPasswordResetMailSender;
import testsupport.RealCsrf;

/**
 * MB-T075·MB-T077(통합): 비밀번호 재설정 요청·확정 API(MB-D034, MB-D035). 실제 보안 체인·PostgreSQL·Redis를 쓰고, 메일은
 * 대역으로 링크만 확인한다(작업 넘기기는 테스트에서 동기).
 */
@SpringBootTest
@AutoConfigureMockMvc
@AppIntegrationTest
class PasswordResetApiIntegrationTest {

    private static final String PASSWORD = "correct horse battery staple";
    private static final String NEW_PASSWORD = "a brand new secret 9";
    private static final String REQUEST = "/api/v1/auth/password-reset";
    private static final String CONFIRM = "/api/v1/auth/password-reset/confirm";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private CapturingOtpMailSender otpMail;

    @Autowired
    private CapturingPasswordResetMailSender resetMail;

    private String csrfToken;

    @BeforeEach
    void issueCsrf() throws Exception {
        csrfToken = RealCsrf.issue(mockMvc);
    }

    @AfterEach
    void cleanUp() {
        otpMail.reset();
        resetMail.reset();
        jdbc.update("DELETE FROM member_oauth_accounts");
        jdbc.update("DELETE FROM members");
        redis.delete(redis.keys("*"));
    }

    @Test
    void activeLocalMemberGetsOneLinkWithTheTokenInTheFragment() throws Exception { // MB-T075
        signupAndActivate("tester01");

        String body = request("Tester01@Example.com").andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(body).isEmpty();
        assertThat(resetMail.sent()).singleElement().satisfies(sent -> {
            assertThat(sent.email()).isEqualTo("tester01@example.com");
            assertThat(sent.link()).matches("https://app\\.test/password-reset#token=[A-Za-z0-9_-]{43}");
        });
    }

    @Test
    void unknownPendingDisabledAndGoogleAllGetTheSameAcceptedWithoutMail() throws Exception { // MB-T075
        signup("pending1"); // 가입만 해서 PENDING
        signupAndActivate("disabled1");
        jdbc.update("UPDATE members SET account_status = 'DISABLED' WHERE username = 'disabled1'");
        jdbc.update("""
                INSERT INTO members (email, email_verified, nickname, role, account_type, account_status,
                                     created_at, updated_at)
                VALUES ('google1@example.com', true, 'g', 'USER', 'GOOGLE', 'ACTIVE', now(), now())
                """);

        for (String email : new String[] {"nobody@example.com", "pending1@example.com", "disabled1@example.com",
                "google1@example.com"}) {
            request(email).andExpect(status().isAccepted());
        }

        assertThat(resetMail.sent()).isEmpty();
    }

    @Test
    void ipLimitIsTooManyRequestsAfterTwentyRequests() throws Exception { // MB-T075
        for (int i = 0; i < 20; i++) {
            request("nobody" + i + "@example.com").andExpect(status().isAccepted());
        }

        request("nobody@example.com").andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"));
    }

    @Test
    void confirmSetsTheNewPasswordLogsOutEverywhereAndTheLinkWorksOnce() throws Exception { // MB-T077
        signupAndActivate("tester01");
        Browser first = login("tester01", PASSWORD);
        Browser second = login("tester01", PASSWORD);
        request("tester01@example.com");
        String token = resetMail.lastTokenFor("tester01@example.com");

        confirm(token, NEW_PASSWORD).andExpect(status().isNoContent());

        // PR #37 CodeRabbit: 그 회원의 모든 세션이 Access·Refresh 둘 다 무효다(MB-D034 ③)
        for (Browser browser : new Browser[] {first, second}) {
            mockMvc.perform(get("/api/v1/members/me").cookie(browser.access())).andExpect(status().isUnauthorized());
            mockMvc.perform(post("/api/v1/auth/refresh").with(RealCsrf.token(csrfToken)).cookie(browser.refresh()))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("AUTH_REFRESH_INVALID"));
        }
        mockMvc.perform(loginRequest("tester01", PASSWORD)).andExpect(status().isUnauthorized());
        clearOtpInterval();
        mockMvc.perform(loginRequest("tester01", NEW_PASSWORD)).andExpect(status().isOk());
        confirm(token, "another new secret 7")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEMBER_PASSWORD_RESET_TOKEN_INVALID"));
    }

    @Test
    void invalidNewPasswordKeepsTheLinkUsable() throws Exception { // MB-T077
        signupAndActivate("tester01");
        request("tester01@example.com");
        String token = resetMail.lastTokenFor("tester01@example.com");

        confirm(token, "short")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_INVALID_INPUT"))
                .andExpect(jsonPath("$.errors[0].field").value("newPassword"));

        confirm(token, NEW_PASSWORD).andExpect(status().isNoContent());
    }

    @Test
    void unknownTokenOrMissingCsrfIsRejected() throws Exception { // MB-T077
        confirm("A".repeat(43), NEW_PASSWORD)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEMBER_PASSWORD_RESET_TOKEN_INVALID"));
        mockMvc.perform(post(CONFIRM).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + "A".repeat(43) + "\",\"newPassword\":\"" + NEW_PASSWORD + "\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_CSRF_INVALID"));
    }

    @Test
    void successfulResetLiftsALoginBlock() throws Exception { // MB-T077
        signupAndActivate("tester01");
        for (int i = 0; i < 10; i++) {
            mockMvc.perform(loginRequest("tester01", "wrong password!!"));
        }
        mockMvc.perform(loginRequest("tester01", PASSWORD)).andExpect(status().isTooManyRequests());
        request("tester01@example.com");

        confirm(resetMail.lastTokenFor("tester01@example.com"), NEW_PASSWORD).andExpect(status().isNoContent());

        clearOtpInterval();
        mockMvc.perform(loginRequest("tester01", NEW_PASSWORD)).andExpect(status().isOk());
    }

    private ResultActions request(String email) throws Exception {
        return mockMvc.perform(post(REQUEST).with(RealCsrf.token(csrfToken)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\"}"));
    }

    private ResultActions confirm(String token, String newPassword) throws Exception {
        return mockMvc.perform(post(CONFIRM).with(RealCsrf.token(csrfToken)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"token\":\"" + token + "\",\"newPassword\":\"" + newPassword + "\"}"));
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

    private void signupAndActivate(String username) throws Exception {
        signup(username);
        login(username, PASSWORD);
    }

    /** 로그인을 마친 브라우저 한 개의 인증 쿠키. */
    record Browser(Cookie access, Cookie refresh) {
    }

    private Browser login(String username, String password) throws Exception {
        clearOtpInterval();
        MockHttpServletResponse login = mockMvc.perform(loginRequest(username, password))
                .andExpect(status().isOk()).andReturn().getResponse();
        Cookie challenge = cookie(login, MemberAuthCookies.OTP_CHALLENGE);
        MockHttpServletResponse verified = mockMvc.perform(post("/api/v1/auth/otp/verify")
                        .with(RealCsrf.token(csrfToken)).cookie(challenge).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + otpMail.lastCodeFor(username + "@example.com") + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse();
        return new Browser(cookie(verified, AuthCookieNames.ACCESS_TOKEN),
                cookie(verified, MemberAuthCookies.REFRESH_TOKEN));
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
