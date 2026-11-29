package com.yhs.livestreaming.member;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.yhs.livestreaming.global.auth.AuthCookieNames;
import com.yhs.livestreaming.global.auth.LoginSessionStoreUnavailableException;
import com.yhs.livestreaming.member.app.session.MemberAuthStateRevoker;
import com.yhs.livestreaming.member.in.MemberAuthCookies;
import com.yhs.livestreaming.member.out.redis.RedisMemberAuthStateRevoker;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import testsupport.AppIntegrationTest;
import testsupport.CapturingOtpMailSender;
import testsupport.RealCsrf;

/**
 * MB-T096(통합): 모든 기기 로그아웃(MB-D039)과 Redis 정리 실패 시 503(MB-T094의 API 응답). 실제 로그인으로 받은 쿠키와 실제
 * 보안 체인·PostgreSQL·Redis를 쓰고, 실패는 정리 포트 앞에 둔 스위치로 주입한다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@AppIntegrationTest
@Import(LogoutAllApiIntegrationTest.FailingRevoker.class)
class LogoutAllApiIntegrationTest {

    private static final String PASSWORD = "correct horse battery staple";
    private static final String LOGOUT_ALL = "/api/v1/members/me/sessions/revoke-all";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private CapturingOtpMailSender mail;

    @Autowired
    private Switch failSwitch;

    private String csrfToken;

    record Browser(Cookie access, Cookie refresh, String csrf) {
    }

    @BeforeEach
    void issueCsrf() throws Exception {
        csrfToken = RealCsrf.issue(mockMvc);
    }

    @AfterEach
    void cleanUp() {
        failSwitch.fail = false;
        mail.reset();
        jdbc.update("DELETE FROM member_admin_actions");
        jdbc.update("DELETE FROM member_oauth_accounts");
        jdbc.update("DELETE FROM members");
        redis.delete(redis.keys("*"));
    }

    @Test
    void logsOutEveryBrowserIncludingThisOneAndCancelsPendingChallenges() throws Exception { // MB-T096
        long me = signup("tester01");
        Browser here = login("tester01");
        Browser there = login("tester01");
        signup("other001");
        Browser other = login("other001");
        clearOtpInterval();
        mockMvc.perform(loginRequest("tester01")).andExpect(status().isOk()); // 다른 기기에서 진행 중인 로그인
        redis.opsForHash().put("auth:pwreset:" + "t".repeat(64), "memberId", Long.toString(me));
        redis.opsForValue().set("auth:pwreset:member:" + me + ":current", "t".repeat(64));

        MockHttpServletResponse response = mockMvc.perform(post(LOGOUT_ALL).with(RealCsrf.token(here.csrf()))
                        .cookie(here.access()))
                .andExpect(status().isNoContent()).andReturn().getResponse();

        assertThat(response.getCookie(AuthCookieNames.ACCESS_TOKEN).getMaxAge()).isZero();
        assertThat(response.getCookie(MemberAuthCookies.REFRESH_TOKEN).getMaxAge()).isZero();
        assertThat(response.getCookie(MemberAuthCookies.OTP_CHALLENGE).getMaxAge()).isZero();
        Cookie renewedCsrf = response.getCookie(RealCsrf.COOKIE);
        assertThat(renewedCsrf).isNotNull();
        assertThat(renewedCsrf.getValue()).isNotEqualTo(here.csrf());
        for (Browser browser : new Browser[] {here, there}) {
            mockMvc.perform(get("/api/v1/members/me").cookie(browser.access())).andExpect(status().isUnauthorized());
            mockMvc.perform(post("/api/v1/auth/refresh").with(RealCsrf.token(csrfToken)).cookie(browser.refresh()))
                    .andExpect(status().isUnauthorized());
        }
        assertThat(redis.hasKey("auth:otp:member:" + me + ":current")).isFalse();
        assertThat(redis.hasKey("auth:pwreset:" + "t".repeat(64))).isTrue();
        mockMvc.perform(get("/api/v1/members/me").cookie(other.access())).andExpect(status().isOk());
    }

    @Test
    void requiresAuthenticationAndCsrf() throws Exception { // MB-T096
        signup("tester01");
        Browser here = login("tester01");

        mockMvc.perform(post(LOGOUT_ALL).with(RealCsrf.token(csrfToken))).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_UNAUTHENTICATED"));
        mockMvc.perform(post(LOGOUT_ALL).cookie(here.access())).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_CSRF_INVALID"));
        mockMvc.perform(get("/api/v1/members/me").cookie(here.access())).andExpect(status().isOk());
    }

    @Test
    void storeFailureKeepsTheCookiesAndCsrfForARetry() throws Exception { // MB-T096: 503, 쿠키·CSRF 유지
        signup("tester01");
        Browser here = login("tester01");
        failSwitch.fail = true;

        MockHttpServletResponse response = mockMvc.perform(post(LOGOUT_ALL).with(RealCsrf.token(here.csrf()))
                        .cookie(here.access()))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("AUTH_SESSION_STORE_UNAVAILABLE"))
                .andReturn().getResponse();

        assertThat(response.getCookie(AuthCookieNames.ACCESS_TOKEN)).isNull();
        assertThat(response.getCookie(RealCsrf.COOKIE)).isNull();
        failSwitch.fail = false;
        mockMvc.perform(get("/api/v1/members/me").cookie(here.access())).andExpect(status().isOk());
    }

    @Test
    void adminChangeWithAStoreFailureIsUnavailableAndChangesNothing() throws Exception { // MB-T094(API)
        long target = signup("tester01");
        Browser targetBrowser = login("tester01");
        signup("admin001");
        login("admin001");
        jdbc.update("UPDATE members SET role = 'ADMIN' WHERE username = 'admin001'");
        Browser admin = login("admin001");
        failSwitch.fail = true;

        mockMvc.perform(put("/api/v1/admin/members/" + target + "/status").with(RealCsrf.token(admin.csrf()))
                        .cookie(admin.access()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"DISABLED\",\"reason\":\"사유\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("AUTH_SESSION_STORE_UNAVAILABLE"));

        failSwitch.fail = false;
        assertThat(jdbc.queryForObject("SELECT account_status FROM members WHERE id = ?", String.class, target))
                .isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM member_admin_actions", Long.class)).isZero();
        mockMvc.perform(get("/api/v1/members/me").cookie(targetBrowser.access())).andExpect(status().isOk());
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder loginRequest(String username) {
        return post("/api/v1/auth/login").with(RealCsrf.token(csrfToken)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + username + "\",\"password\":\"" + PASSWORD + "\"}");
    }

    private long signup(String username) throws Exception {
        String body = """
                {"username":"%s","password":"%s","passwordConfirm":"%s","email":"%s@example.com","nickname":"테스터"}
                """.formatted(username, PASSWORD, PASSWORD, username);
        mockMvc.perform(post("/api/v1/auth/signup").with(RealCsrf.token(csrfToken))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated());
        return jdbc.queryForObject("SELECT id FROM members WHERE username = ?", Long.class, username);
    }

    private Browser login(String username) throws Exception {
        clearOtpInterval();
        MockHttpServletResponse login = mockMvc.perform(loginRequest(username))
                .andExpect(status().isOk()).andReturn().getResponse();
        Cookie challenge = cookie(login, MemberAuthCookies.OTP_CHALLENGE);
        MockHttpServletResponse verified = mockMvc.perform(post("/api/v1/auth/otp/verify")
                        .with(RealCsrf.token(csrfToken)).cookie(challenge).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + mail.lastCodeFor(username + "@example.com") + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse();
        return new Browser(cookie(verified, AuthCookieNames.ACCESS_TOKEN),
                cookie(verified, MemberAuthCookies.REFRESH_TOKEN), cookie(verified, RealCsrf.COOKIE).getValue());
    }

    private void clearOtpInterval() {
        redis.delete(redis.keys("auth:otp:member:*:last-issued"));
    }

    private static Cookie cookie(MockHttpServletResponse response, String name) {
        Cookie cookie = response.getCookie(name);
        assertThat(cookie).as("쿠키 " + name).isNotNull();
        return new Cookie(cookie.getName(), cookie.getValue());
    }

    static final class Switch {
        volatile boolean fail;
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class FailingRevoker {

        @Bean
        Switch revokerSwitch() {
            return new Switch();
        }

        @Bean
        @Primary
        MemberAuthStateRevoker switchableRevoker(RedisMemberAuthStateRevoker real, Switch failSwitch) {
            return (memberId, scope) -> {
                if (failSwitch.fail) {
                    throw new LoginSessionStoreUnavailableException("injected revoke failure", null);
                }
                real.revoke(memberId, scope);
            };
        }
    }
}
