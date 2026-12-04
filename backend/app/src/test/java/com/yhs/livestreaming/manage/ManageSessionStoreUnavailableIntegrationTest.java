package com.yhs.livestreaming.manage;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.global.auth.AuthCookieNames;
import com.yhs.livestreaming.global.security.jwt.AccessTokenIssuer;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import testsupport.CapturingOtpMailSenderConfiguration;
import testsupport.PostgresTestcontainersConfiguration;
import testsupport.SecurityTestEndpoints;
import testsupport.StubBreachedPasswordCheckerConfiguration;

/**
 * BC-T045: 로그인 세션 저장소 장애 때 관리 화면 경로는 G-D018의 503·fail-closed를 그대로 유지하고(인증 주체 없이 통과하지
 * 않음) HTML 오류 화면으로 응답한다(BC-D036). REST 503 ProblemDetail은 바뀌지 않는다. 오류 화면 forward가 실제
 * 내장 Tomcat에서 보안 체인을 다시 거치는 경우까지 보려고 RANDOM_PORT로 띄운다(MockMvc는 forward하지 않는다).
 * Redis는 닿지 않는 주소로 둔다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.data.redis.host=127.0.0.1",
        "spring.data.redis.port=1",
        "spring.data.redis.timeout=500ms",
        "spring.data.redis.connect-timeout=300ms"})
@ActiveProfiles("test")
@Import({PostgresTestcontainersConfiguration.class, StubBreachedPasswordCheckerConfiguration.class,
        CapturingOtpMailSenderConfiguration.class, SecurityTestEndpoints.class})
class ManageSessionStoreUnavailableIntegrationTest {

    private static final String SID = "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789-_AbCdE";

    @Value("${local.server.port}")
    private int port;

    @Autowired
    private AccessTokenIssuer issuer;

    private final HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();

    @Test
    void manageRequestWithValidTokenRendersServiceUnavailablePage() throws Exception {
        HttpResponse<String> response = send("/manage", accessCookie());

        assertThat(response.statusCode()).isEqualTo(503);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).startsWith("text/html"));
        assertThat(response.body()).contains("data-error-status=\"503\"").doesNotContain("data-result");
    }

    @Test
    void manageRequestWithoutTokenStillRedirectsToLogin() throws Exception {
        HttpResponse<String> response = send("/manage", null);

        assertThat(response.statusCode()).isEqualTo(302);
        assertThat(response.headers().firstValue("Location")).hasValueSatisfying(
                location -> assertThat(location).endsWith("/login?from=%2Fmanage"));
    }

    @Test
    void restRequestKeepsProblemDetail503() throws Exception {
        HttpResponse<String> response = send("/test/protected/me", accessCookie());

        assertThat(response.statusCode()).isEqualTo(503);
        assertThat(response.body()).contains("\"code\":\"AUTH_SESSION_STORE_UNAVAILABLE\"");
    }

    private String accessCookie() {
        return AuthCookieNames.ACCESS_TOKEN + "="
                + issuer.issue(42L, "USER", SID, Instant.now().plus(Duration.ofDays(1))).value();
    }

    private HttpResponse<String> send(String path, String cookie) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(10)).GET();
        if (cookie != null) {
            request.header("Cookie", cookie);
        }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
