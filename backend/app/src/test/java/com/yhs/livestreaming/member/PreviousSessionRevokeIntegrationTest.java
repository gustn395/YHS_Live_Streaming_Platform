package com.yhs.livestreaming.member;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.yhs.livestreaming.global.auth.AuthCookieNames;
import com.yhs.livestreaming.member.in.MemberAuthCookies;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import testsupport.AppIntegrationTest;
import testsupport.CapturingOtpMailSender;
import testsupport.RealCsrf;
import testsupport.SecurityTestEndpoints;

/**
 * MB-T103(LOCAL)·MB-T104·MB-T105(통합): OTP 로그인 완료 때 요청 쿠키가 증명하는 이전 로그인 세션 폐기(MB-D041). 실제 보안
 * 체인·CSRF·PostgreSQL·Redis를 쓴다. GOOGLE 경로는 {@code GoogleOAuthLoginIntegrationTest}, 부분 실패·시점은 member 단위
 * 테스트가 맡는다. 경합은 서버 처리 순서(Rotation 먼저 / 폐기 먼저)만 고정한다. 실제 브라우저의 응답 도착 순서는 검증하지 않는다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@AppIntegrationTest
@Import(SecurityTestEndpoints.class)
class PreviousSessionRevokeIntegrationTest {

    private static final String PASSWORD = "correct horse battery staple";
    private static final String PROTECTED = "/test/protected/me";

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
    record Browser(long memberId, Cookie access, Cookie refresh, String csrf) {

        String sessionId(StringRedisTemplate redis) {
            return redis.keys("auth:session:*").stream().map(key -> key.substring("auth:session:".length()))
                    .filter(sid -> refreshHash(redis).equals(redis.opsForHash().get("auth:session:" + sid,
                            "refreshHash")))
                    .findFirst().orElseThrow();
        }

        private String refreshHash(StringRedisTemplate redis) {
            return sha256(refresh.getValue());
        }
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

    // ----- MB-T103 LOCAL 재로그인 -----

    @Test
    void reLoginRevokesThePreviousSessionOfThisBrowserOnly() throws Exception { // MB-T103
        long me = signup("tester01");
        Browser before = login("tester01", me);
        String previousSid = before.sessionId(redis);
        Browser otherDevice = login("tester01", me);

        Browser after = login("tester01", me, before.access(), before.refresh());

        mockMvc.perform(get(PROTECTED).cookie(before.access())).andExpect(status().isUnauthorized());
        mockMvc.perform(refresh(before.refresh(), after.csrf())).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_REFRESH_INVALID"));
        mockMvc.perform(get(PROTECTED).cookie(after.access())).andExpect(status().isOk());
        mockMvc.perform(get(PROTECTED).cookie(otherDevice.access())).andExpect(status().isOk());
        assertThat(redis.hasKey("auth:session:" + previousSid)).isFalse();
        assertThat(redis.opsForSet().members("auth:member:" + me + ":sessions"))
                .doesNotContain(previousSid)
                .contains(after.sessionId(redis), otherDevice.sessionId(redis));
    }

    // ----- MB-T104 다른 회원·USED Refresh -----

    @Test
    void loggingInAsAnotherMemberRevokesTheCookieSessionOfThePreviousMemberOnly() throws Exception { // MB-T104
        long alice = signup("alice01");
        long bob = signup("bob01");
        Browser aliceHere = login("alice01", alice);
        Browser aliceElsewhere = login("alice01", alice);

        Browser bobHere = login("bob01", bob, aliceHere.access(), aliceHere.refresh());

        mockMvc.perform(get(PROTECTED).cookie(aliceHere.access())).andExpect(status().isUnauthorized());
        mockMvc.perform(get(PROTECTED).cookie(aliceElsewhere.access())).andExpect(status().isOk());
        mockMvc.perform(get(PROTECTED).cookie(bobHere.access())).andExpect(status().isOk());
        assertThat(redis.opsForSet().members("auth:member:" + alice + ":sessions"))
                .containsExactly(aliceElsewhere.sessionId(redis));
    }

    @Test
    void usedRefreshOnlyStillRevokesItsSession() throws Exception { // MB-T104
        long me = signup("tester01");
        Browser before = login("tester01", me);
        String previousSid = before.sessionId(redis);
        MockHttpServletResponse rotated = mockMvc.perform(refresh(before.refresh(), before.csrf()))
                .andExpect(status().isOk()).andReturn().getResponse();
        Cookie currentRefresh = cookie(rotated, MemberAuthCookies.REFRESH_TOKEN);

        login("tester01", me, null, before.refresh()); // 교체 전(USED) Refresh만 보낸다

        assertThat(redis.hasKey("auth:session:" + previousSid)).isFalse();
        assertThat(redis.hasKey("auth:refresh:" + sha256(currentRefresh.getValue()))).isFalse();
    }

    // ----- MB-T105 Refresh와 재로그인 경합(서버 처리 순서) -----

    @Test
    void rotationFirstThenReLoginWithThePreRotationCookieRevokesAndTheRotatedRefreshIsRejected() throws Exception {
        long me = signup("tester01"); // MB-T105: 다른 탭의 Refresh가 먼저 처리되고, 재로그인 요청은 교체 전 쿠키를 실었다
        Browser before = login("tester01", me);
        MockHttpServletResponse rotated = mockMvc.perform(refresh(before.refresh(), before.csrf()))
                .andExpect(status().isOk()).andReturn().getResponse();
        Cookie rotatedRefresh = cookie(rotated, MemberAuthCookies.REFRESH_TOKEN);
        Cookie rotatedAccess = cookie(rotated, AuthCookieNames.ACCESS_TOKEN);

        Browser after = login("tester01", me, before.access(), before.refresh());

        MockHttpServletResponse late = mockMvc.perform(refresh(rotatedRefresh, after.csrf()))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("AUTH_REFRESH_INVALID"))
                .andReturn().getResponse();
        assertAuthCookiesCleared(late); // 기존 계약(MB-D020) 그대로
        mockMvc.perform(get(PROTECTED).cookie(rotatedAccess)).andExpect(status().isUnauthorized());
        mockMvc.perform(get(PROTECTED).cookie(after.access())).andExpect(status().isOk());
    }

    @Test
    void reLoginFirstThenThePreviousRefreshIsRejectedWithTheExistingCookieContract() throws Exception {
        long me = signup("tester01"); // MB-T105: 재로그인(이전 세션 폐기)이 먼저 처리되고, 다른 탭의 Refresh가 뒤에 왔다
        Browser before = login("tester01", me);

        Browser after = login("tester01", me, before.access(), before.refresh());

        MockHttpServletResponse late = mockMvc.perform(refresh(before.refresh(), after.csrf()))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("AUTH_REFRESH_INVALID"))
                .andReturn().getResponse();
        assertAuthCookiesCleared(late);
        mockMvc.perform(get(PROTECTED).cookie(after.access())).andExpect(status().isOk());
    }

    @Test
    void wrongOtpWithPreviousCookiesKeepsThePreviousSession() throws Exception { // MB-T102(통합): OTP 오류는 폐기 없음
        long me = signup("tester01");
        Browser before = login("tester01", me);
        redis.delete(redis.keys("auth:otp:member:*:last-issued"));
        MockHttpServletResponse primary = mockMvc.perform(post("/api/v1/auth/login").with(RealCsrf.token(csrfToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"tester01\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse();
        String code = mail.lastCodeFor("tester01@example.com");
        String wrong = code.equals("0000") ? "0001" : "0000";

        mockMvc.perform(post("/api/v1/auth/otp/verify").with(RealCsrf.token(csrfToken))
                        .cookie(cookie(primary, MemberAuthCookies.OTP_CHALLENGE), before.access(), before.refresh())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"code\":\"" + wrong + "\"}"))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("AUTH_OTP_MISMATCH"));

        mockMvc.perform(get(PROTECTED).cookie(before.access())).andExpect(status().isOk());
        mockMvc.perform(refresh(before.refresh(), before.csrf())).andExpect(status().isOk());
    }

    @Test
    void loginWithoutPreviousCookiesKeepsEveryExistingSession() throws Exception { // MB-T103: 다른 기기 세션 유지
        long me = signup("tester01");
        Browser first = login("tester01", me);

        Browser second = login("tester01", me);

        mockMvc.perform(get(PROTECTED).cookie(first.access())).andExpect(status().isOk());
        mockMvc.perform(get(PROTECTED).cookie(second.access())).andExpect(status().isOk());
        assertThat(redis.keys("auth:session:*")).hasSize(2);
    }

    // ----- 도우미 -----

    private long signup(String username) throws Exception {
        String body = """
                {"username":"%s","password":"%s","passwordConfirm":"%s","email":"%s@example.com","nickname":"테스터"}
                """.formatted(username, PASSWORD, PASSWORD, username);
        String created = mockMvc.perform(post("/api/v1/auth/signup").with(RealCsrf.token(csrfToken))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return Long.parseLong(created.replaceAll(".*\"memberId\":(\\d+).*", "$1"));
    }

    private Browser login(String username, long memberId) throws Exception {
        return login(username, memberId, null, null);
    }

    /** 1차 인증 → OTP 확인. OTP 확인 요청에 이 브라우저의 이전 Access·Refresh 쿠키(있으면)를 함께 싣는다. */
    private Browser login(String username, long memberId, Cookie previousAccess, Cookie previousRefresh)
            throws Exception {
        redis.delete(redis.keys("auth:otp:member:*:last-issued")); // 같은 회원의 연속 로그인(OTP 발급 간격만 비움)
        MockHttpServletResponse primary = mockMvc.perform(post("/api/v1/auth/login").with(RealCsrf.token(csrfToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse();
        List<Cookie> cookies = new ArrayList<>();
        cookies.add(cookie(primary, MemberAuthCookies.OTP_CHALLENGE));
        if (previousAccess != null) {
            cookies.add(previousAccess);
        }
        if (previousRefresh != null) {
            cookies.add(previousRefresh);
        }
        MockHttpServletResponse verified = mockMvc.perform(post("/api/v1/auth/otp/verify")
                        .with(RealCsrf.token(csrfToken)).cookie(cookies.toArray(Cookie[]::new))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + mail.lastCodeFor(username + "@example.com") + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse();
        return new Browser(memberId, cookie(verified, AuthCookieNames.ACCESS_TOKEN),
                cookie(verified, MemberAuthCookies.REFRESH_TOKEN), cookie(verified, RealCsrf.COOKIE).getValue());
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder refresh(
            Cookie refreshCookie, String csrf) {
        return post("/api/v1/auth/refresh").with(RealCsrf.token(csrf)).cookie(refreshCookie);
    }

    private static void assertAuthCookiesCleared(MockHttpServletResponse response) {
        assertThat(setCookie(response, AuthCookieNames.ACCESS_TOKEN)).contains("Max-Age=0").contains("Path=/");
        assertThat(setCookie(response, MemberAuthCookies.REFRESH_TOKEN)).contains("Max-Age=0")
                .contains("Path=/api/v1/auth");
    }

    private static Cookie cookie(MockHttpServletResponse response, String name) {
        Cookie cookie = response.getCookie(name);
        assertThat(cookie).as("쿠키 " + name).isNotNull();
        return new Cookie(cookie.getName(), cookie.getValue());
    }

    private static String setCookie(MockHttpServletResponse response, String name) {
        return response.getHeaders("Set-Cookie").stream().filter(value -> value.startsWith(name + "=")).findFirst()
                .orElseThrow(() -> new AssertionError("Set-Cookie 없음: " + name));
    }

    private static String sha256(String value) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.US_ASCII)));
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
