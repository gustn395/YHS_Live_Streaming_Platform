package com.yhs.livestreaming.member;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.yhs.livestreaming.member.in.MemberClientIpProperties;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import testsupport.AppIntegrationTest;
import testsupport.RealCsrf;

/**
 * MB-T143: 신뢰 프록시 판정이 모든 요청 제한 범위(가입·로그인·OTP 확인·재발송·Refresh·비밀번호 재설정·Google 시작·콜백)에
 * 같은 방식으로 적용된다(MB-D050 ⑧). 신뢰 대역은 설정값(환경변수와 같은 키)으로만 켠다.
 */
@SpringBootTest(properties = "member.client-ip.trusted-proxies=127.0.0.1/32,::1/128")
@AutoConfigureMockMvc
@AppIntegrationTest
class ClientIpTrustedProxyIntegrationTest {

    private static final String CLIENT = "198.51.100.23";
    private static final String UNTRUSTED_PEER = "192.0.2.50";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private MemberClientIpProperties clientIp;

    private String csrfToken;

    @BeforeEach
    void issueCsrfToken() throws Exception {
        csrfToken = RealCsrf.issue(mockMvc);
    }

    @AfterEach
    void cleanUp() {
        redis.delete(redis.keys("*"));
    }

    @Test
    void configuredRangesAreBound() {
        assertThat(clientIp.trustedProxies()).containsExactly("127.0.0.1/32", "::1/128");
    }

    @Test
    void everyAuthApiScopeUsesTheForwardedClientBehindATrustedProxy() throws Exception {
        for (MockHttpServletRequestBuilder request : authApiRequests()) {
            mockMvc.perform(request.with(RealCsrf.token(csrfToken)).with(peer("127.0.0.1"))
                    .header("X-Forwarded-For", "203.0.113.200, " + CLIENT));
        }

        assertThat(rateLimitKeys()).containsExactlyInAnyOrderElementsOf(keys(CLIENT,
                "signup", "login", "otp", "refresh", "password-reset", "password-reset-confirm"));
        assertThat(redis.opsForValue().get(key("otp", CLIENT))).isEqualTo("2"); // OTP 확인·재발송이 같은 키
    }

    @Test
    void untrustedPeersAreCountedByTheirOwnAddressWhateverTheHeaderSays() throws Exception {
        for (MockHttpServletRequestBuilder request : authApiRequests()) {
            mockMvc.perform(request.with(RealCsrf.token(csrfToken)).with(peer(UNTRUSTED_PEER))
                    .header("X-Forwarded-For", CLIENT));
        }

        assertThat(rateLimitKeys()).containsExactlyInAnyOrderElementsOf(keys(UNTRUSTED_PEER,
                "signup", "login", "otp", "refresh", "password-reset", "password-reset-confirm"));
        assertThat(redis.opsForValue().get(key("otp", UNTRUSTED_PEER))).isEqualTo("2"); // OTP 확인·재발송이 같은 키
    }

    @Test
    void googleStartAndCallbackUseTheSameResolution() throws Exception {
        mockMvc.perform(get("/api/v1/auth/oauth2/authorization/google").with(peer("::1"))
                .header("X-Forwarded-For", CLIENT));
        mockMvc.perform(get("/api/v1/auth/oauth2/code/google").param("code", "c").param("state", "s")
                .with(peer("0:0:0:0:0:0:0:1")).header("X-Forwarded-For", CLIENT));
        mockMvc.perform(get("/api/v1/auth/oauth2/authorization/google").with(peer(UNTRUSTED_PEER))
                .header("X-Forwarded-For", CLIENT));

        assertThat(rateLimitKeys()).containsExactlyInAnyOrder(
                key("oauth-start", CLIENT), key("login", CLIENT), key("oauth-start", UNTRUSTED_PEER));
    }

    @Test
    void forgedLeftValuesDoNotChangeTheCounter() throws Exception { // MB-T138, MB-D050 ④: 왼쪽 위조 값은 키에 영향 없음
        for (String forged : new String[]{"203.0.113.1", "unknown", "1.2.3", "10.0.0.1, 10.0.0.2"}) {
            mockMvc.perform(login().with(RealCsrf.token(csrfToken)).with(peer("127.0.0.1"))
                    .header("X-Forwarded-For", forged + ", " + CLIENT));
        }

        assertThat(rateLimitKeys()).containsExactly(key("login", CLIENT));
        assertThat(redis.opsForValue().get(key("login", CLIENT))).isEqualTo("4");
    }

    private MockHttpServletRequestBuilder[] authApiRequests() {
        return new MockHttpServletRequestBuilder[]{
                json(post("/api/v1/auth/signup"), """
                        {"username":"proxy01","password":"correct horse battery staple",
                         "passwordConfirm":"correct horse battery staple","email":"proxy01@example.com","nickname":"프록시"}
                        """),
                login(),
                json(post("/api/v1/auth/otp/verify"), "{\"code\":\"1234\"}"),
                post("/api/v1/auth/otp/resend"),
                post("/api/v1/auth/refresh"),
                json(post("/api/v1/auth/password-reset"), "{\"email\":\"nobody@example.com\"}"),
                json(post("/api/v1/auth/password-reset/confirm"),
                        "{\"token\":\"" + "A".repeat(43) + "\",\"newPassword\":\"another horse battery staple\"}")};
    }

    private static MockHttpServletRequestBuilder login() {
        return json(post("/api/v1/auth/login"), "{\"username\":\"nobody01\",\"password\":\"wrong password here\"}");
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder builder, String body) {
        return builder.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static RequestPostProcessor peer(String remoteAddr) {
        return request -> {
            request.setRemoteAddr(remoteAddr);
            return request;
        };
    }

    private Set<String> rateLimitKeys() {
        return redis.keys("ratelimit:*");
    }

    private static Set<String> keys(String subject, String... scopes) {
        return java.util.Arrays.stream(scopes).map(scope -> key(scope, subject))
                .collect(java.util.stream.Collectors.toSet());
    }

    private static String key(String scope, String subject) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(subject.getBytes(StandardCharsets.UTF_8));
            return "ratelimit:" + scope + ":" + HexFormat.of().formatHex(digest);
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
