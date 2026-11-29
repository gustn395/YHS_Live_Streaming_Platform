package com.yhs.livestreaming.member;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.yhs.livestreaming.global.auth.AuthCookieNames;
import com.yhs.livestreaming.member.in.MemberAuthCookies;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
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
import testsupport.RealCsrf;

/**
 * MB-T083~MB-T090·MB-T095(통합): 관리자 회원 API(MB-D036~MB-D038, G-D017). 실제 로그인(비밀번호 → OTP)으로 받은 쿠키와 실제
 * 보안 체인·PostgreSQL·Redis를 쓴다. 첫 관리자는 README 절차처럼 DB에서 role을 바꾼 뒤 다시 로그인해 만든다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@AppIntegrationTest
class AdminMemberApiIntegrationTest {

    private static final String PASSWORD = "correct horse battery staple";
    private static final String MEMBERS = "/api/v1/admin/members";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private CapturingOtpMailSender mail;

    private String csrfToken;

    record Browser(Cookie access, Cookie refresh, String csrf) {
    }

    @BeforeEach
    void issueCsrf() throws Exception {
        csrfToken = RealCsrf.issue(mockMvc);
    }

    @AfterEach
    void cleanUp() {
        mail.reset();
        jdbc.update("DELETE FROM member_admin_actions");
        jdbc.update("DELETE FROM member_oauth_accounts");
        jdbc.update("DELETE FROM members");
        redis.delete(redis.keys("*"));
    }

    // ----- 인가·조회 -----

    @Test
    void adminApiRequiresTheAdminRoleAndCsrfForChanges() throws Exception { // MB-T083
        long user = signup("tester01");
        Browser userBrowser = login("tester01");
        Browser admin = admin("admin001");

        mockMvc.perform(get(MEMBERS)).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_UNAUTHENTICATED"));
        mockMvc.perform(get(MEMBERS).cookie(userBrowser.access())).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_ACCESS_DENIED"));
        mockMvc.perform(get(MEMBERS).cookie(admin.access())).andExpect(status().isOk());
        mockMvc.perform(put(MEMBERS + "/" + user + "/status").cookie(admin.access())
                        .contentType(MediaType.APPLICATION_JSON).content(statusBody("DISABLED", "사유")))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("AUTH_CSRF_INVALID"));
        mockMvc.perform(put(MEMBERS + "/" + user + "/status").with(RealCsrf.token(userBrowser.csrf()))
                        .cookie(userBrowser.access()).contentType(MediaType.APPLICATION_JSON)
                        .content(statusBody("DISABLED", "사유")))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("AUTH_ACCESS_DENIED"));
        assertThat(accountStatus(user)).isEqualTo("ACTIVE");
    }

    @Test
    void listsWithPagingFiltersPrefixSearchAndNoStore() throws Exception { // MB-T084
        Browser admin = admin("admin001");
        long kim = signup("kim0001");
        signup("lee0001");
        long pending = signup("kimpending");
        login("kim0001");
        login("lee0001");

        mockMvc.perform(get(MEMBERS).cookie(admin.access()))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.totalElements").value(4))
                .andExpect(jsonPath("$.totalPages").value(1))
                .andExpect(jsonPath("$.items[0].memberId").value(pending));
        mockMvc.perform(get(MEMBERS).param("username", " KIM ").param("status", "ACTIVE").param("role", "USER")
                        .param("accountType", "LOCAL").cookie(admin.access()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.items[0].memberId").value(kim));
        mockMvc.perform(get(MEMBERS).param("email", "lee0001@").cookie(admin.access()))
                .andExpect(jsonPath("$.totalElements").value(1));
        mockMvc.perform(get(MEMBERS).param("page", "1").param("size", "2").cookie(admin.access()))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.totalPages").value(2));
        mockMvc.perform(get(MEMBERS).param("size", "101").cookie(admin.access()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("COMMON_INVALID_INPUT"));
        mockMvc.perform(get(MEMBERS).param("username", "k").cookie(admin.access()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("COMMON_INVALID_INPUT"));
        // 해석할 수 없는 enum 값은 프레임워크 오류라 global 계약대로 COMMON_BAD_REQUEST다(docs/global/module.md)
        mockMvc.perform(get(MEMBERS).param("status", "SLEEPING").cookie(admin.access()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("COMMON_BAD_REQUEST"));
    }

    @Test
    void detailShowsBusinessFieldsOnly() throws Exception { // MB-T085
        Browser admin = admin("admin001");
        long user = signup("tester01");

        mockMvc.perform(get(MEMBERS + "/" + user).cookie(admin.access()))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.memberId").value(user))
                .andExpect(jsonPath("$.accountType").value("LOCAL"))
                .andExpect(jsonPath("$.username").value("tester01"))
                .andExpect(jsonPath("$.email").value("tester01@example.com"))
                .andExpect(jsonPath("$.emailVerified").value(false))
                .andExpect(jsonPath("$.nickname").value("테스터"))
                .andExpect(jsonPath("$.role").value("USER"))
                .andExpect(jsonPath("$.accountStatus").value("PENDING"))
                .andExpect(jsonPath("$.createdAt").exists())
                .andExpect(jsonPath("$.updatedAt").exists())
                .andExpect(jsonPath("$", not(hasKey("passwordHash"))))
                .andExpect(jsonPath("$", not(hasKey("providerUserId"))));
        mockMvc.perform(get(MEMBERS + "/" + (user + 1000)).cookie(admin.access()))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("MEMBER_NOT_FOUND"));
    }

    @Test
    void googleMembersHaveAnExplicitNullUsername() throws Exception { // MB-T085
        Browser admin = admin("admin001");
        long google = jdbc.queryForObject("INSERT INTO members (username, password_hash, email, email_verified, "
                + "nickname, role, account_type, account_status, created_at, updated_at) VALUES (NULL, NULL, "
                + "'g@example.com', true, '구글', 'USER', 'GOOGLE', 'ACTIVE', now(), now()) RETURNING id", Long.class);

        mockMvc.perform(get(MEMBERS + "/" + google).cookie(admin.access()))
                .andExpect(jsonPath("$", hasKey("username")))
                .andExpect(jsonPath("$.username").value(nullValue()));
    }

    // ----- 정지·해제·역할 변경 -----

    @Test
    void disablingRevokesEverySessionOfTheTargetOnly() throws Exception { // MB-T086
        Browser admin = admin("admin001");
        long target = signup("tester01");
        Browser first = login("tester01");
        Browser second = login("tester01");
        signup("other001");
        Browser other = login("other001");

        changeStatus(admin, target, "DISABLED", "운영 정책 위반")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.memberId").value(target))
                .andExpect(jsonPath("$.accountStatus").value("DISABLED"));

        for (Browser browser : new Browser[] {first, second}) {
            mockMvc.perform(get("/api/v1/members/me").cookie(browser.access())).andExpect(status().isUnauthorized());
            refresh(browser).andExpect(status().isUnauthorized());
        }
        mockMvc.perform(get("/api/v1/members/me").cookie(other.access())).andExpect(status().isOk());
        clearOtpInterval();
        mockMvc.perform(loginRequest("tester01")).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEMBER_ACCOUNT_DISABLED"));
        assertThat(jdbc.queryForMap("SELECT action, before_value, after_value, reason FROM member_admin_actions "
                + "WHERE target_member_id = ?", target))
                .containsEntry("action", "STATUS_CHANGE").containsEntry("before_value", "ACTIVE")
                .containsEntry("after_value", "DISABLED").containsEntry("reason", "운영 정책 위반");
    }

    @Test
    void loginInProgressCannotFinishAfterDisabling() throws Exception { // LOCAL 로그인과 관리자 정지의 경합
        Browser admin = admin("admin001");
        long target = signup("tester01");
        login("tester01");
        clearOtpInterval();
        MockHttpServletResponse pending = mockMvc.perform(loginRequest("tester01"))
                .andExpect(status().isOk()).andReturn().getResponse();
        String code = mail.lastCodeFor("tester01@example.com");

        changeStatus(admin, target, "DISABLED", "사유").andExpect(status().isOk());

        MockHttpServletResponse verified = mockMvc.perform(post("/api/v1/auth/otp/verify")
                        .with(RealCsrf.token(csrfToken)).cookie(cookie(pending, MemberAuthCookies.OTP_CHALLENGE))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"code\":\"" + code + "\"}"))
                .andExpect(status().isUnauthorized()).andReturn().getResponse();
        assertThat(verified.getCookie(AuthCookieNames.ACCESS_TOKEN)).isNull();
    }

    @Test
    void enablingRemovesLeftoverEvidenceAndRestoresNoSession() throws Exception { // MB-T087
        Browser admin = admin("admin001");
        long target = signup("tester01");
        Browser before = login("tester01");
        changeStatus(admin, target, "DISABLED", "정지").andExpect(status().isOk());
        // 정지 중 늦게 발급된 Challenge·재설정 토큰(MB-D038 ④ b·c의 반대 순서: 해제 전에 남은 것)
        redis.opsForHash().put("auth:otp:challenge:late", "memberId", Long.toString(target));
        redis.opsForValue().set("auth:otp:member:" + target + ":current", "late");
        redis.opsForHash().put("auth:pwreset:" + "t".repeat(64), "memberId", Long.toString(target));
        redis.opsForValue().set("auth:pwreset:member:" + target + ":current", "t".repeat(64));

        changeStatus(admin, target, "ACTIVE", "해제").andExpect(status().isOk())
                .andExpect(jsonPath("$.accountStatus").value("ACTIVE"));

        assertThat(redis.hasKey("auth:otp:challenge:late")).isFalse();
        assertThat(redis.hasKey("auth:pwreset:" + "t".repeat(64))).isFalse();
        mockMvc.perform(get("/api/v1/members/me").cookie(before.access())).andExpect(status().isUnauthorized());
        Browser after = login("tester01");
        mockMvc.perform(get("/api/v1/members/me").cookie(after.access())).andExpect(status().isOk());
    }

    @Test
    void roleChangeRevokesSessionsAndReLoginGetsTheNewRole() throws Exception { // MB-T088
        Browser admin = admin("admin001");
        long target = signup("tester01");
        Browser asUser = login("tester01");

        changeRole(admin, target, "ADMIN", "승격").andExpect(status().isOk()).andExpect(jsonPath("$.role").value("ADMIN"));
        mockMvc.perform(get("/api/v1/members/me").cookie(asUser.access())).andExpect(status().isUnauthorized());
        Browser asAdmin = login("tester01");
        assertThat(roleClaim(asAdmin)).isEqualTo("ADMIN");
        mockMvc.perform(get(MEMBERS).cookie(asAdmin.access())).andExpect(status().isOk());

        changeRole(admin, target, "USER", "강등").andExpect(status().isOk());
        mockMvc.perform(get(MEMBERS).cookie(asAdmin.access())).andExpect(status().isUnauthorized());
        refresh(asAdmin).andExpect(status().isUnauthorized());
        Browser demoted = login("tester01");
        assertThat(roleClaim(demoted)).isEqualTo("USER");
        mockMvc.perform(get(MEMBERS).cookie(demoted.access())).andExpect(status().isForbidden());
    }

    @Test
    void invalidTransitionsAndInputsChangeNothing() throws Exception { // MB-T089
        Browser admin = admin("admin001");
        long pending = signup("pending01");
        long active = signup("tester01");
        login("tester01");

        changeStatus(admin, pending, "DISABLED", "사유").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEMBER_ADMIN_TRANSITION_NOT_ALLOWED"));
        changeStatus(admin, active, "ACTIVE", "사유").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEMBER_ADMIN_TRANSITION_NOT_ALLOWED"));
        changeRole(admin, active, "USER", "사유").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEMBER_ADMIN_TRANSITION_NOT_ALLOWED"));
        changeStatus(admin, active, "DISABLED", "").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_INVALID_INPUT"));
        changeStatus(admin, active, "DISABLED", "가".repeat(201)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_INVALID_INPUT"));
        changeStatus(admin, active, "SLEEPING", "사유").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_BAD_REQUEST")); // 읽을 수 없는 본문(global 계약)
        changeStatus(admin, active + 1000, "DISABLED", "사유").andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("MEMBER_NOT_FOUND"));

        assertThat(accountStatus(active)).isEqualTo("ACTIVE");
        assertThat(accountStatus(pending)).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM member_admin_actions", Long.class)).isZero();
    }

    @Test
    void adminsCannotDisableOrDemoteThemselves() throws Exception { // MB-T090
        Browser admin = admin("admin001");
        long self = memberId("admin001");

        changeStatus(admin, self, "DISABLED", "사유").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEMBER_ADMIN_SELF_CHANGE_FORBIDDEN"));
        changeRole(admin, self, "USER", "사유").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEMBER_ADMIN_SELF_CHANGE_FORBIDDEN"));
        mockMvc.perform(get(MEMBERS).cookie(admin.access())).andExpect(status().isOk());
    }

    @Test
    void anotherAdminCanBeDemotedWhileOneActiveAdminRemains() throws Exception { // MB-T090
        Browser first = admin("admin001");
        Browser second = admin("admin002");

        changeRole(first, memberId("admin002"), "USER", "강등").andExpect(status().isOk());
        // 강등된 관리자의 이전 쿠키는 세션 폐기로 막힌다(요청자 재확인 전에 필터에서 401)
        changeStatus(second, memberId("admin001"), "DISABLED", "사유").andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM members WHERE role = 'ADMIN' "
                + "AND account_status = 'ACTIVE'", Long.class)).isEqualTo(1);
    }

    // ----- Refresh 경합(MB-D038 ②) -----

    @Test
    void refreshRotatedBeforeTheChangeLeavesNoUsableTokens() throws Exception { // MB-T095: Rotation 먼저
        Browser admin = admin("admin001");
        long target = signup("tester01");
        Browser browser = login("tester01");
        MockHttpServletResponse rotated = refresh(browser).andExpect(status().isOk()).andReturn().getResponse();
        Browser renewed = new Browser(cookie(rotated, AuthCookieNames.ACCESS_TOKEN),
                cookie(rotated, MemberAuthCookies.REFRESH_TOKEN), browser.csrf());

        changeStatus(admin, target, "DISABLED", "사유").andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/members/me").cookie(renewed.access())).andExpect(status().isUnauthorized());
        refresh(renewed).andExpect(status().isUnauthorized());
        refresh(browser).andExpect(status().isUnauthorized());
    }

    @Test
    void refreshAfterTheChangeIsRefused() throws Exception { // MB-T095: 폐기 먼저
        Browser admin = admin("admin001");
        long target = signup("tester01");
        Browser browser = login("tester01");

        changeRole(admin, target, "ADMIN", "승격").andExpect(status().isOk());

        refresh(browser).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/members/me").cookie(browser.access())).andExpect(status().isUnauthorized());
    }

    // ----- 도우미 -----

    private ResultActions changeStatus(Browser admin, long target, String status, String reason) throws Exception {
        return mockMvc.perform(put(MEMBERS + "/" + target + "/status").with(RealCsrf.token(admin.csrf()))
                .cookie(admin.access()).contentType(MediaType.APPLICATION_JSON).content(statusBody(status, reason)));
    }

    private ResultActions changeRole(Browser admin, long target, String role, String reason) throws Exception {
        return mockMvc.perform(put(MEMBERS + "/" + target + "/role").with(RealCsrf.token(admin.csrf()))
                .cookie(admin.access()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"role\":\"" + role + "\",\"reason\":\"" + reason + "\"}"));
    }

    private static String statusBody(String status, String reason) {
        return "{\"status\":\"" + status + "\",\"reason\":\"" + reason + "\"}";
    }

    private ResultActions refresh(Browser browser) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/refresh").with(RealCsrf.token(csrfToken)).cookie(browser.refresh()));
    }

    /** README 절차: 가입·첫 로그인으로 ACTIVE가 된 회원을 DB에서 ADMIN으로 바꾸고 다시 로그인한다. */
    private Browser admin(String username) throws Exception {
        signup(username);
        login(username);
        jdbc.update("UPDATE members SET role = 'ADMIN', updated_at = now() WHERE username = ? "
                + "AND account_status = 'ACTIVE' AND role = 'USER'", username);
        Browser browser = login(username);
        assertThat(roleClaim(browser)).isEqualTo("ADMIN");
        return browser;
    }

    private long memberId(String username) {
        return jdbc.queryForObject("SELECT id FROM members WHERE username = ?", Long.class, username);
    }

    private String accountStatus(long id) {
        return jdbc.queryForObject("SELECT account_status FROM members WHERE id = ?", String.class, id);
    }

    private static String roleClaim(Browser browser) {
        String payload = new String(Base64.getUrlDecoder().decode(browser.access().getValue().split("\\.")[1]),
                StandardCharsets.UTF_8);
        int at = payload.indexOf("\"role\":\"") + 8;
        return payload.substring(at, payload.indexOf('"', at));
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
        return memberId(username);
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
}
