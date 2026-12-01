package com.yhs.livestreaming.member;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.yhs.livestreaming.global.auth.AuthCookieNames;
import com.yhs.livestreaming.member.in.MemberAuthCookies;
import jakarta.servlet.http.Cookie;
import java.util.Map;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import testsupport.AppIntegrationTest;
import testsupport.CapturingOtpMailSender;
import testsupport.CapturingWithdrawalOtpMailSender;
import testsupport.RealCsrf;
import testsupport.RedisSnapshot;

/**
 * MB-T121(통합): LOCAL 회원 탈퇴(MB-D045). MB-T130~MB-T132(통합): 예상 memberId 불일치 409·누락·형식 오류 400, 아무것도
 * 바꾸지 않음(MB-D048). 실제 로그인으로 받은 쿠키, 실제 보안 체인·PostgreSQL·Redis를 쓴다. GOOGLE 탈퇴는
 * 가짜 OIDC 공급자가 있는 {@code GoogleOAuthLoginIntegrationTest}에서 본다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@AppIntegrationTest
class WithdrawalApiIntegrationTest {

    private static final String PASSWORD = "correct horse battery staple";
    private static final String WITHDRAW = "/api/v1/members/me/withdrawal";
    private static final String WITHDRAWAL_OTP = "/api/v1/members/me/withdrawal/otp";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private CapturingOtpMailSender mail;

    @Autowired
    private CapturingWithdrawalOtpMailSender withdrawalMail;

    private String csrfToken;

    record Browser(long memberId, Cookie access, Cookie refresh, String csrf) {
    }

    @BeforeEach
    void issueCsrf() throws Exception {
        csrfToken = RealCsrf.issue(mockMvc);
    }

    @AfterEach
    void cleanUp() {
        mail.reset();
        withdrawalMail.reset();
        jdbc.update("DELETE FROM member_admin_actions");
        jdbc.update("DELETE FROM member_oauth_accounts");
        jdbc.update("DELETE FROM members");
        redis.delete(redis.keys("*"));
    }

    @Test
    void localMemberWithdrawsAndEverySessionEnds() throws Exception { // MB-T121
        long me = signup("tester01");
        Browser here = login("tester01");
        Browser there = login("tester01");

        MockHttpServletResponse response = mockMvc.perform(withdrawWithPassword(here, PASSWORD))
                .andExpect(status().isNoContent()).andReturn().getResponse();

        assertThat(response.getCookie(AuthCookieNames.ACCESS_TOKEN).getMaxAge()).isZero();
        assertThat(response.getCookie(MemberAuthCookies.REFRESH_TOKEN).getMaxAge()).isZero();
        assertThat(response.getCookie(MemberAuthCookies.OTP_CHALLENGE).getMaxAge()).isZero();
        assertThat(response.getCookie(RealCsrf.COOKIE).getValue()).isNotEqualTo(here.csrf());
        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM members WHERE id = ?", me);
        assertThat(row).containsEntry("account_status", "WITHDRAWN").containsEntry("username", null)
                .containsEntry("password_hash", null).containsEntry("email", "withdrawn-" + me + "@withdrawn.invalid")
                .containsEntry("nickname", "탈퇴한 회원");
        for (Browser browser : new Browser[] {here, there}) {
            mockMvc.perform(get("/api/v1/members/me").cookie(browser.access())).andExpect(status().isUnauthorized());
            mockMvc.perform(post("/api/v1/auth/refresh").with(RealCsrf.token(csrfToken)).cookie(browser.refresh()))
                    .andExpect(status().isUnauthorized());
        }
        assertThat(redis.keys("auth:member:" + me + ":*")).isEmpty();
    }

    @Test
    void theSameUsernameAndEmailCanSignUpAgainAsANewMember() throws Exception { // MB-T121, MB-D045 ⑥
        long me = signup("tester01");
        mockMvc.perform(withdrawWithPassword(login("tester01"), PASSWORD))
                .andExpect(status().isNoContent());

        long again = signup("tester01");

        assertThat(again).isNotEqualTo(me);
        login("tester01");
    }

    @Test
    void wrongPasswordIsBadRequestAndSharesTheChangeCounter() throws Exception { // MB-T121, MB-D045 ②
        signup("tester01");
        Browser here = login("tester01");
        for (int i = 0; i < 9; i++) {
            mockMvc.perform(put("/api/v1/members/me/password").with(RealCsrf.token(here.csrf())).cookie(here.access())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"currentPassword\":\"wrong password\",\"newPassword\":\"another long password\"}"))
                    .andExpect(status().isBadRequest());
        }

        mockMvc.perform(withdrawWithPassword(here, "wrong password"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("MEMBER_PASSWORD_CHANGE_TEMPORARILY_BLOCKED"));
        assertThat(jdbc.queryForObject("SELECT account_status FROM members", String.class)).isEqualTo("ACTIVE");
        mockMvc.perform(get("/api/v1/members/me").cookie(here.access())).andExpect(status().isOk());
    }

    @Test
    void wrongPasswordOnceIsBadRequestAndKeepsTheSession() throws Exception { // MB-T121
        signup("tester01");
        Browser here = login("tester01");

        mockMvc.perform(withdrawWithPassword(here, "wrong password"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEMBER_CURRENT_PASSWORD_MISMATCH"));
        mockMvc.perform(get("/api/v1/members/me").cookie(here.access())).andExpect(status().isOk());
    }

    @Test
    void localMemberCannotUseTheOtpMethod() throws Exception { // MB-T121, MB-D045 ②
        signup("tester01");
        Browser here = login("tester01");

        mockMvc.perform(issueOtp(here, expecting(here.memberId())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEMBER_WITHDRAWAL_METHOD_MISMATCH"));
        mockMvc.perform(withdraw(here, "{\"otp\":\"1234\",\"expectedMemberId\":" + here.memberId() + "}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEMBER_WITHDRAWAL_METHOD_MISMATCH"));
    }

    @Test
    void bothOrNeitherProofIsInvalidInput() throws Exception { // MB-T121: 둘 중 하나만
        signup("tester01");
        Browser here = login("tester01");

        mockMvc.perform(withdraw(here, expecting(here.memberId()))).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_INVALID_INPUT"));
        mockMvc.perform(withdraw(here, "{\"password\":\"x\",\"otp\":\"1234\",\"expectedMemberId\":" + here.memberId() + "}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_INVALID_INPUT"));
    }

    @Test
    void requiresAuthenticationAndCsrf() throws Exception { // MB-T121
        signup("tester01");
        Browser here = login("tester01");

        mockMvc.perform(post(WITHDRAW).with(RealCsrf.token(csrfToken)).contentType(MediaType.APPLICATION_JSON)
                        .content(passwordBody(PASSWORD, here.memberId())))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("AUTH_UNAUTHENTICATED"));
        mockMvc.perform(post(WITHDRAW).cookie(here.access()).contentType(MediaType.APPLICATION_JSON)
                        .content(passwordBody(PASSWORD, here.memberId())))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("AUTH_CSRF_INVALID"));
    }

    @Test
    void lastAdminCannotWithdrawButAnotherAdminCan() throws Exception { // MB-T121, MB-D045 ①
        signup("admin001");
        jdbc.update("UPDATE members SET role = 'ADMIN' WHERE username = 'admin001'");
        Browser admin = login("admin001");

        mockMvc.perform(withdrawWithPassword(admin, PASSWORD))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("MEMBER_LAST_ADMIN_PROTECTED"));

        signup("admin002");
        jdbc.update("UPDATE members SET role = 'ADMIN' WHERE username = 'admin002'");
        login("admin002");
        mockMvc.perform(withdrawWithPassword(admin, PASSWORD)).andExpect(status().isNoContent());
    }

    @Test
    void adminsSeeWithdrawnMembersButCannotChangeThem() throws Exception { // MB-T122, MB-D045 ⑧
        long gone = signup("tester01");
        mockMvc.perform(withdrawWithPassword(login("tester01"), PASSWORD))
                .andExpect(status().isNoContent());
        signup("admin001");
        jdbc.update("UPDATE members SET role = 'ADMIN' WHERE username = 'admin001'");
        Browser admin = login("admin001");

        mockMvc.perform(get("/api/v1/admin/members").param("status", "WITHDRAWN").cookie(admin.access()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.items[0].memberId").value(gone))
                .andExpect(jsonPath("$.items[0].accountStatus").value("WITHDRAWN"))
                .andExpect(jsonPath("$.items[0].nickname").value("탈퇴한 회원"))
                .andExpect(jsonPath("$.items[0].username").isEmpty());
        mockMvc.perform(put("/api/v1/admin/members/" + gone + "/status").with(RealCsrf.token(admin.csrf()))
                        .cookie(admin.access()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"ACTIVE\",\"reason\":\"사유\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEMBER_ADMIN_TRANSITION_NOT_ALLOWED"));
        mockMvc.perform(put("/api/v1/admin/members/" + gone + "/role").with(RealCsrf.token(admin.csrf()))
                        .cookie(admin.access()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"ADMIN\",\"reason\":\"사유\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEMBER_ADMIN_TRANSITION_NOT_ALLOWED"));
    }

    @Test
    void adminsCannotForceAWithdrawalThroughTheStatusApi() throws Exception { // MB-T122, MB-D045 ①: 관리자 강제 탈퇴 없음
        long target = signup("tester01");
        Browser targetBrowser = login("tester01");
        signup("admin001");
        jdbc.update("UPDATE members SET role = 'ADMIN' WHERE username = 'admin001'");
        Browser admin = login("admin001");

        mockMvc.perform(put("/api/v1/admin/members/" + target + "/status").with(RealCsrf.token(admin.csrf()))
                        .cookie(admin.access()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"WITHDRAWN\",\"reason\":\"사유\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEMBER_ADMIN_TRANSITION_NOT_ALLOWED"));
        assertThat(jdbc.queryForObject("SELECT account_status FROM members WHERE id = ?", String.class, target))
                .isEqualTo("ACTIVE");
        mockMvc.perform(get("/api/v1/members/me").cookie(targetBrowser.access())).andExpect(status().isOk());
    }

    @Test
    void theLastTwoAdminsWithdrawingTogetherLeaveOneAdminWithItsSessions() throws Exception { // MB-T124(실제 Redis)
        long first = signup("admin001");
        long second = signup("admin002");
        jdbc.update("UPDATE members SET role = 'ADMIN'");
        Browser a = login("admin001");
        Browser b = login("admin002");
        java.util.concurrent.CyclicBarrier barrier = new java.util.concurrent.CyclicBarrier(2);
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        java.util.List<Integer> statuses;
        try {
            java.util.List<java.util.concurrent.Future<Integer>> futures = new java.util.ArrayList<>();
            for (Browser browser : new Browser[] {a, b}) {
                futures.add(pool.submit(() -> {
                    barrier.await(10, java.util.concurrent.TimeUnit.SECONDS);
                    return mockMvc.perform(withdrawWithPassword(browser, PASSWORD)).andReturn()
                            .getResponse().getStatus();
                }));
            }
            statuses = new java.util.ArrayList<>();
            for (java.util.concurrent.Future<Integer> future : futures) {
                statuses.add(future.get(30, java.util.concurrent.TimeUnit.SECONDS));
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(statuses).containsExactlyInAnyOrder(204, 409);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM members WHERE role = 'ADMIN' AND account_status = 'ACTIVE'",
                Long.class)).isEqualTo(1L);
        long withdrawn = jdbc.queryForObject("SELECT id FROM members WHERE account_status = 'WITHDRAWN'", Long.class);
        long kept = withdrawn == first ? second : first;
        assertThat(redis.keys("auth:member:" + withdrawn + ":*")).isEmpty();
        assertThat(redis.hasKey("auth:member:" + kept + ":sessions")).isTrue();
        mockMvc.perform(get("/api/v1/members/me").cookie(withdrawn == first ? b.access() : a.access()))
                .andExpect(status().isOk());
    }


    // ----- 예상 memberId(MB-D048) -----

    @Test
    void mismatchedExpectedMemberCannotWithdrawAndChangesNothing() throws Exception { // MB-T130
        signup("tester01");
        Browser here = login("tester01");
        long other = signup("other001");
        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM members WHERE id = ?", here.memberId());
        Map<String, String> before = RedisSnapshot.of(redis);

        for (String password : new String[] {PASSWORD, "wrong password"}) {
            MockHttpServletResponse response = mockMvc.perform(withdraw(here, passwordBody(password, other)))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("MEMBER_EXPECTED_MEMBER_MISMATCH"))
                    .andReturn().getResponse();
            assertThat(response.getCookies()).isEmpty();
        }

        assertThat(jdbc.queryForMap("SELECT * FROM members WHERE id = ?", here.memberId())).isEqualTo(row);
        assertThat(RedisSnapshot.of(redis)).isEqualTo(before); // 세션·비밀번호 변경 실패 카운터 그대로
        mockMvc.perform(get("/api/v1/members/me").cookie(here.access())).andExpect(status().isOk());
    }

    @Test
    void mismatchedExpectedMemberIssuesNoWithdrawalOtp() throws Exception { // MB-T131: 계정 유형 확인보다 먼저
        signup("tester01");
        Browser here = login("tester01");
        long other = signup("other001");
        Map<String, String> before = RedisSnapshot.of(redis);

        MockHttpServletResponse response = mockMvc.perform(issueOtp(here, expecting(other)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEMBER_EXPECTED_MEMBER_MISMATCH"))
                .andReturn().getResponse();

        assertThat(response.getCookies()).isEmpty();
        assertThat(withdrawalMail.sent()).isEmpty();
        assertThat(RedisSnapshot.of(redis)).isEqualTo(before);
    }

    @Test
    void missingOrMalformedExpectedMemberIdIsBadRequestAndChangesNothing() throws Exception { // MB-T132
        signup("tester01");
        Browser here = login("tester01");
        long me = here.memberId();
        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM members WHERE id = ?", me);
        Map<String, String> before = RedisSnapshot.of(redis);
        String password = "\"password\":\"" + PASSWORD + "\"";

        for (Map.Entry<String, String> entry : LogoutAllApiIntegrationTest.malformedBodies(me).entrySet()) {
            String body = entry.getKey();
            // 탈퇴: 맞는 비밀번호와 함께 보내도 거부한다. 탈퇴 OTP 발급: 본문만 다르다
            String withdrawal = body.startsWith("{\"") ? "{" + password + "," + body.substring(1)
                    : body.equals("{}") ? "{" + password + "}" : body;
            for (MockHttpServletRequestBuilder request : java.util.List.of(withdraw(here, withdrawal),
                    issueOtp(here, body))) {
                MockHttpServletResponse response = mockMvc.perform(request).andReturn().getResponse();
                assertThat(response.getStatus()).as(withdrawal).isEqualTo(400);
                assertThat(response.getContentAsString()).as(withdrawal).contains("\"" + entry.getValue() + "\"");
                assertThat(response.getCookies()).as(withdrawal).isEmpty();
            }
        }
        // Content-Type·본문 없이 보낸 요청도 400이다
        for (String path : new String[] {WITHDRAW, WITHDRAWAL_OTP}) {
            MockHttpServletResponse bare = mockMvc.perform(post(path).with(RealCsrf.token(here.csrf()))
                    .cookie(here.access())).andReturn().getResponse();
            assertThat(bare.getStatus()).as(path).isEqualTo(400);
            assertThat(bare.getContentAsString()).as(path).contains("\"COMMON_BAD_REQUEST\"");
            assertThat(bare.getCookies()).as(path).isEmpty();
        }

        assertThat(jdbc.queryForMap("SELECT * FROM members WHERE id = ?", me)).isEqualTo(row);
        assertThat(RedisSnapshot.of(redis)).isEqualTo(before);
        assertThat(withdrawalMail.sent()).isEmpty();
    }

    @Test
    void authenticationAndCsrfAreCheckedBeforeTheBody() throws Exception { // MB-T132, MB-D048 ④
        signup("tester01");
        Browser here = login("tester01");
        long other = signup("other001");
        String[][] cases = {{WITHDRAW, "{\"password\":\"" + PASSWORD + "\",\"expectedMemberId\":\"x\"}"},
                {WITHDRAWAL_OTP, "{\"expectedMemberId\":\"x\"}"}};
        for (String[] c : cases) {
            mockMvc.perform(post(c[0]).with(RealCsrf.token(csrfToken)).contentType(MediaType.APPLICATION_JSON)
                            .content(c[1]))
                    .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("AUTH_UNAUTHENTICATED"));
        }
        for (String path : new String[] {WITHDRAW, WITHDRAWAL_OTP}) {
            mockMvc.perform(post(path).cookie(here.access()).contentType(MediaType.APPLICATION_JSON)
                            .content(passwordBody(PASSWORD, other)))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("AUTH_CSRF_INVALID"));
        }
        mockMvc.perform(get("/api/v1/members/me").cookie(here.access())).andExpect(status().isOk());
    }

    private MockHttpServletRequestBuilder withdrawWithPassword(Browser browser, String password) {
        return withdraw(browser, passwordBody(password, browser.memberId()));
    }

    private MockHttpServletRequestBuilder issueOtp(Browser browser, String body) {
        return post(WITHDRAWAL_OTP).with(RealCsrf.token(browser.csrf())).cookie(browser.access())
                .contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static String passwordBody(String password, long expectedMemberId) {
        return "{\"password\":\"" + password + "\",\"expectedMemberId\":" + expectedMemberId + "}";
    }

    private static String expecting(long memberId) {
        return "{\"expectedMemberId\":" + memberId + "}";
    }

    private MockHttpServletRequestBuilder withdraw(Browser browser, String body) {
        return post(WITHDRAW).with(RealCsrf.token(browser.csrf())).cookie(browser.access())
                .contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private MockHttpServletRequestBuilder loginRequest(String username) {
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
        redis.delete(redis.keys("auth:otp:member:*:last-issued"));
        MockHttpServletResponse login = mockMvc.perform(loginRequest(username))
                .andExpect(status().isOk()).andReturn().getResponse();
        Cookie challenge = cookie(login, MemberAuthCookies.OTP_CHALLENGE);
        MockHttpServletResponse verified = mockMvc.perform(post("/api/v1/auth/otp/verify")
                        .with(RealCsrf.token(csrfToken)).cookie(challenge).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + mail.lastCodeFor(username + "@example.com") + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse();
        return new Browser(jdbc.queryForObject("SELECT id FROM members WHERE username = ?", Long.class, username),
                cookie(verified, AuthCookieNames.ACCESS_TOKEN),
                cookie(verified, MemberAuthCookies.REFRESH_TOKEN), cookie(verified, RealCsrf.COOKIE).getValue());
    }

    private static Cookie cookie(MockHttpServletResponse response, String name) {
        Cookie cookie = response.getCookie(name);
        assertThat(cookie).as("쿠키 " + name).isNotNull();
        return new Cookie(cookie.getName(), cookie.getValue());
    }
}
