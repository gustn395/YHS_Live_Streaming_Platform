package com.yhs.livestreaming.member;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.yhs.livestreaming.global.auth.AuthCookieNames;
import com.yhs.livestreaming.member.in.MemberAuthCookies;
import com.yhs.livestreaming.global.security.jwt.AccessTokenIssuer;
import jakarta.servlet.http.Cookie;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import testsupport.CapturingOtpMailSenderConfiguration;
import testsupport.PostgresTestcontainersConfiguration;
import testsupport.RealCsrf;
import testsupport.SecurityTestEndpoints;
import testsupport.StubBreachedPasswordCheckerConfiguration;

/**
 * MB-T029: Redis를 쓸 수 없으면 가입·로그인·OTP·로그인 세션 검증을 503으로 거부하고 인증 쿠키를 주지 않는다(MB-D019, fail-closed).
 * 공개 경로는 세션 저장소 장애에도 인증 주체 없이 계속한다(G-D018). Redis 컨테이너 없이 닿지 않는 주소로 띄운다.
 */
@SpringBootTest(properties = {
        "spring.data.redis.host=127.0.0.1",
        "spring.data.redis.port=1",
        "spring.data.redis.timeout=500ms",
        "spring.data.redis.connect-timeout=300ms"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import({PostgresTestcontainersConfiguration.class, StubBreachedPasswordCheckerConfiguration.class,
        CapturingOtpMailSenderConfiguration.class, SecurityTestEndpoints.class})
class RedisUnavailableIntegrationTest {

    private static final String PASSWORD = "correct horse battery staple";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AccessTokenIssuer issuer;

    @Autowired
    private JdbcTemplate jdbc;

    /** 실제 초기 발급 API로 받은 CSRF 토큰(G-D014). spring-security-test의 csrf()는 공유 컨텍스트의 저장소를 바꿔 쓰지 않는다. */
    private String csrfToken;

    @BeforeEach
    void issueCsrf() throws Exception {
        csrfToken = RealCsrf.issue(mockMvc);
    }

    private RequestPostProcessor csrf() {
        return RealCsrf.token(csrfToken);
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM broadcasts");
        jdbc.update("DELETE FROM members");
    }

    @Test
    void signupIsRejectedWhenRateLimitStoreIsDown() throws Exception {
        mockMvc.perform(post("/api/v1/auth/signup").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username":"tester01","password":"%s","passwordConfirm":"%s",
                                 "email":"tester@example.com","nickname":"테스터"}""".formatted(PASSWORD, PASSWORD)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("COMMON_RATE_LIMIT_UNAVAILABLE"));
    }

    @Test
    void loginAndOtpAreRejectedWithoutCookies() throws Exception {
        MockHttpServletResponse login = mockMvc.perform(post("/api/v1/auth/login").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"tester01\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isServiceUnavailable())
                .andReturn().getResponse();
        MockHttpServletResponse verify = mockMvc.perform(post("/api/v1/auth/otp/verify").with(csrf())
                        .cookie(new Cookie(MemberAuthCookies.OTP_CHALLENGE, "x".repeat(43)))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"code\":\"1234\"}"))
                .andExpect(status().isServiceUnavailable())
                .andReturn().getResponse();

        assertThat(login.getHeaders("Set-Cookie")).noneMatch(value -> value.startsWith("__"));
        assertThat(verify.getHeaders("Set-Cookie")).noneMatch(value -> value.startsWith("__"));
    }

    @Test
    void validAccessTokenIsNotTrustedWhenSessionStoreIsDown() throws Exception {
        String sid = "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789-_AbCdE";
        String token = issuer.issue(42L, "USER", sid, Instant.now().plus(Duration.ofDays(1))).value();

        mockMvc.perform(get("/test/protected/me").cookie(new Cookie(AuthCookieNames.ACCESS_TOKEN, token)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("AUTH_SESSION_STORE_UNAVAILABLE"));
    }

    @Test
    void myProfileIsServiceUnavailableWhenSessionStoreIsDown() throws Exception { // MB-T055(MB-D028, G-D007)
        String sid = "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789-_AbCdE";
        String token = issuer.issue(42L, "USER", sid, Instant.now().plus(Duration.ofDays(1))).value();

        mockMvc.perform(get("/api/v1/members/me").cookie(new Cookie(AuthCookieNames.ACCESS_TOKEN, token)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("AUTH_SESSION_STORE_UNAVAILABLE"));
    }
    @Test
    void publicBroadcastDetailWorksWithValidAccessTokenWhenSessionStoreIsDown() throws Exception { // G-D018
        long id = insertBroadcast();

        MockHttpServletResponse response = mockMvc.perform(get("/api/v1/broadcasts/" + id)
                        .cookie(new Cookie(AuthCookieNames.ACCESS_TOKEN, validToken())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andReturn().getResponse();

        assertThat(response.getHeaders("Set-Cookie")).noneMatch(value -> value.startsWith(AuthCookieNames.ACCESS_TOKEN));
    }

    @Test
    void publicBroadcastDetailWorksWithoutAccessTokenWhenSessionStoreIsDown() throws Exception { // G-D018
        long id = insertBroadcast();

        mockMvc.perform(get("/api/v1/broadcasts/" + id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id));
    }

    @Test
    void publicBroadcastListWorksWithValidAccessTokenWhenSessionStoreIsDown() throws Exception { // G-D018, BC-T006
        long id = insertLiveBroadcast();

        MockHttpServletResponse response = mockMvc.perform(get("/api/v1/broadcasts")
                        .cookie(new Cookie(AuthCookieNames.ACCESS_TOKEN, validToken())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(id))
                .andReturn().getResponse();

        assertThat(response.getHeaders("Set-Cookie")).noneMatch(value -> value.startsWith(AuthCookieNames.ACCESS_TOKEN));
    }

    @Test
    void publicBroadcastListWorksWithoutAccessTokenWhenSessionStoreIsDown() throws Exception { // G-D018, BC-T006
        long id = insertLiveBroadcast();

        mockMvc.perform(get("/api/v1/broadcasts"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(id));
    }

    @Test
    void broadcastCreateIsServiceUnavailableWhenSessionStoreIsDown() throws Exception { // G-D007, G-D018
        mockMvc.perform(post("/api/v1/broadcasts").with(csrf())
                        .cookie(new Cookie(AuthCookieNames.ACCESS_TOKEN, validToken()))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"방송\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("AUTH_SESSION_STORE_UNAVAILABLE"));

        assertThat(jdbc.queryForObject("SELECT count(*) FROM broadcasts", Integer.class)).isZero();
    }

    @Test
    void myBroadcastsIsServiceUnavailableWhenSessionStoreIsDown() throws Exception { // G-D007, G-D018
        mockMvc.perform(get("/api/v1/broadcasts/me").cookie(new Cookie(AuthCookieNames.ACCESS_TOKEN, validToken())))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("AUTH_SESSION_STORE_UNAVAILABLE"));
    }

    private String validToken() {
        String sid = "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789-_AbCdE";
        return issuer.issue(42L, "USER", sid, Instant.now().plus(Duration.ofDays(1))).value();
    }

    /** 공개 목록에 보이는 LIVE 방송 Fixture(BC-D014·BC-D022·BC-D031). */
    private long insertLiveBroadcast() {
        long id = insertBroadcast();
        jdbc.update("UPDATE broadcasts SET status = 'LIVE', active_stream_session_id = gen_random_uuid(), "
                + "started_at = now() WHERE id = ?", id);
        return id;
    }

    /** 도메인을 거치지 않는 READY 방송 Fixture(BC-D014). */
    private long insertBroadcast() {
        long ownerId = jdbc.queryForObject("INSERT INTO members (username, password_hash, email, email_verified, "
                + "nickname, role, account_type, account_status, created_at, updated_at) VALUES ('owner01', 'x', "
                + "'owner01@example.com', true, '방송자', 'USER', 'LOCAL', 'ACTIVE', now(), now()) RETURNING id", Long.class);
        return jdbc.queryForObject("INSERT INTO broadcasts (owner_id, title, stream_path_id, status, version, created_at, "
                + "updated_at) VALUES (?, '방송', 'path-redis-down', 'READY', 0, now(), now()) RETURNING id", Long.class,
                ownerId);
    }
}
