package com.yhs.livestreaming.manage;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.global.auth.AuthCookieNames;
import com.yhs.livestreaming.global.security.jwt.AccessTokenIssuer;
import com.yhs.livestreaming.member.app.session.LoginSessionStore;
import com.yhs.livestreaming.member.app.session.NewLoginSession;
import jakarta.servlet.http.HttpSessionEvent;
import jakarta.servlet.http.HttpSessionListener;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import testsupport.AppIntegrationTest;
import testsupport.ManageTestEndpoints;

/**
 * BC-T044·BC-T045·BC-T046: 실제 내장 Tomcat·Jasper에서 관리 화면 JSP가 렌더링되는지 HTTP로 확인한다(BC-D037).
 * MockMvc는 JSP를 렌더링하지 않으므로 이 테스트가 렌더링·쿠키·세션의 실제 동작을 본다. 리다이렉트는 따라가지 않는다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AppIntegrationTest
@Import({ManageTestEndpoints.class, ManageRenderingIntegrationTest.SessionCounter.class})
class ManageRenderingIntegrationTest {

    private static final String SID = "ReNdErInGtEsTsEsSiOnIdAbCdEfGhIjKlMnOpQrStU";
    private static final Pattern META_TOKEN = Pattern.compile("<meta name=\"_csrf\" content=\"([^\"]+)\"");
    private static final AtomicInteger CREATED_SESSIONS = new AtomicInteger();

    @Value("${local.server.port}")
    private int port;

    @Autowired
    private AccessTokenIssuer issuer;

    @Autowired
    private LoginSessionStore sessions;

    @Autowired
    private StringRedisTemplate redis;

    private final HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
    private String accessCookie;

    @BeforeEach
    void login() {
        Instant expiresAt = Instant.now().plus(Duration.ofDays(7));
        sessions.create(new NewLoginSession(SID, 42L, "e".repeat(64), expiresAt));
        accessCookie = AuthCookieNames.ACCESS_TOKEN + "=" + issuer.issue(42L, "USER", SID, expiresAt).value();
        CREATED_SESSIONS.set(0);
    }

    @AfterEach
    void clean() {
        redis.delete(redis.keys("auth:*"));
    }

    @Test
    void manageHomeIsRenderedByJasperWithCsrfTokenAndCookie() throws Exception {
        HttpResponse<String> response = send(get("/manage").header("Cookie", accessCookie));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).startsWith("text/html"));
        assertThat(response.body()).contains("data-layout=\"manage\"").doesNotContain("<%").doesNotContain("${");
        String rendered = metaToken(response.body());
        String csrfCookie = setCookie(response, "XSRF-TOKEN");
        assertThat(csrfCookie).contains("Path=/").contains("Secure").containsIgnoringCase("SameSite=Strict")
                .doesNotContainIgnoringCase("HttpOnly");
        assertThat(rendered).isNotEqualTo(cookieValue(csrfCookie));
        assertNoSession(response);
    }

    @Test
    void formSubmissionWithRenderedTokenFollowsPrgWithoutSession() throws Exception {
        HttpResponse<String> page = send(get("/manage").header("Cookie", accessCookie));
        String rendered = metaToken(page.body());
        String csrfCookie = "XSRF-TOKEN=" + cookieValue(setCookie(page, "XSRF-TOKEN"));

        HttpResponse<String> submitted = send(HttpRequest.newBuilder(uri("/manage/__test/form"))
                .header("Cookie", accessCookie + "; " + csrfCookie)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("_csrf=" + URLEncoder.encode(rendered, StandardCharsets.UTF_8))));

        assertThat(submitted.statusCode()).isEqualTo(303);
        assertThat(submitted.headers().firstValue("Location")).hasValueSatisfying(
                location -> assertThat(location).endsWith("/manage?result=" + ManageTestEndpoints.SAVED_RESULT));

        HttpResponse<String> landed = send(get("/manage?result=" + ManageTestEndpoints.SAVED_RESULT)
                .header("Cookie", accessCookie + "; " + csrfCookie));
        assertThat(landed.statusCode()).isEqualTo(200);
        assertThat(landed.body()).contains("data-result=\"" + ManageTestEndpoints.SAVED_RESULT + "\"");
        assertNoSession(submitted);
        assertNoSession(landed);
    }

    @Test
    void unknownResultCodeIsIgnoredAndNotReflected() throws Exception {
        HttpResponse<String> response = send(get("/manage?result=%3Cscript%3Ex%3C%2Fscript%3E")
                .header("Cookie", accessCookie));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).doesNotContain("data-result").doesNotContain("<script>x");
    }

    @Test
    void missingCsrfRendersForbiddenErrorPageKeepingTheStatus() throws Exception {
        HttpResponse<String> response = send(HttpRequest.newBuilder(uri("/manage/__test/form"))
                .header("Cookie", accessCookie)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("title=x")));

        assertErrorPage(response, 403);
    }

    @Test
    void anonymousMissingCsrfRendersForbiddenPageOnceWithoutRedirect() throws Exception {
        HttpResponse<String> response = send(HttpRequest.newBuilder(uri("/manage/__test/form"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("title=x")));

        assertErrorPage(response, 403);
        assertThat(response.headers().firstValue("Location")).isEmpty();
    }

    @Test
    void unmappedManagePathRendersNotFoundErrorPage() throws Exception {
        assertErrorPage(send(get("/manage/does-not-exist").header("Cookie", accessCookie)), 404);
    }

    /** BC-T075·BC-D070: 공통 레이아웃 조각(layout-top.jspf)의 한글이 실제 응답 바이트에서 UTF-8로 나온다. */
    @Test
    void manageHomeLayoutKoreanIsUtf8Encoded() throws Exception {
        assertLayoutKoreanIsUtf8(sendBytes(get("/manage").header("Cookie", accessCookie)), 200);
    }

    /** BC-T075·BC-D070: error/ 경로에서 같은 조각을 include하는 관리 화면 오류 화면도 같다. */
    @Test
    void managePathErrorPageLayoutKoreanIsUtf8Encoded() throws Exception {
        assertLayoutKoreanIsUtf8(sendBytes(get("/manage/does-not-exist").header("Cookie", accessCookie)), 404);
    }

    @Test
    void controllerFailureRendersInternalServerErrorPageWithoutInternals() throws Exception {
        HttpResponse<String> response = send(get("/manage/__test/boom").header("Cookie", accessCookie));

        assertErrorPage(response, 500);
        assertThat(response.body()).doesNotContain("IllegalStateException").doesNotContain("테스트 – 응답에");
    }

    @Test
    void anonymousRequestIsRedirectedWithoutRenderingOrSession() throws Exception {
        HttpResponse<String> response = send(get("/manage"));

        assertThat(response.statusCode()).isEqualTo(302);
        assertThat(response.headers().firstValue("Location")).hasValueSatisfying(
                location -> assertThat(location).endsWith("/login?from=%2Fmanage"));
        assertThat(response.body()).doesNotContain("data-layout");
        assertNoSession(response);
    }

    @Test
    void jspFilesCannotBeRequestedDirectly() throws Exception {
        for (String path : List.of("/WEB-INF/views/manage/home.jsp", "/WEB-INF/views/error/manage-error.jsp")) {
            HttpResponse<String> anonymous = send(get(path));
            HttpResponse<String> member = send(get(path).header("Cookie", accessCookie));

            assertThat(anonymous.statusCode()).isNotEqualTo(200);
            assertThat(member.statusCode()).isNotEqualTo(200);
            assertThat(anonymous.body()).doesNotContain("data-layout");
            assertThat(member.body()).doesNotContain("data-layout");
        }
    }

    private void assertErrorPage(HttpResponse<String> response, int status) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).startsWith("text/html"));
        assertThat(response.body()).contains("data-error-status=\"" + status + "\"");
        // forward가 보안 필터·오류 처리로 다시 들어가 화면을 겹쳐 그리거나 반복하지 않는다
        assertThat(response.body().split("data-layout=\"manage\"", -1)).hasSize(2);
        assertThat(response.body()).doesNotContain("<meta name=\"_csrf\"");
        assertNoSession(response);
    }

    private static void assertLayoutKoreanIsUtf8(HttpResponse<byte[]> response, int status) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).startsWith("text/html").containsIgnoringCase("charset=UTF-8"));
        // 헤더 charset에 기대지 않고 실제 응답 바이트를 UTF-8로 디코딩한다
        String body = new String(response.body(), StandardCharsets.UTF_8);
        assertThat(body).contains(">YHS Live 관리<").contains(">서비스로 돌아가기<").contains(" - YHS Live 관리</title>");
        // UTF-8 바이트를 ISO-8859-1로 읽었다가 다시 UTF-8로 쓴 이중 인코딩 문자열이 없다
        String doubleEncoded = new String("관리".getBytes(StandardCharsets.UTF_8), StandardCharsets.ISO_8859_1);
        assertThat(body).doesNotContain(doubleEncoded);
    }

    private void assertNoSession(HttpResponse<String> response) {
        assertThat(response.headers().allValues("Set-Cookie")).noneMatch(value -> value.startsWith("JSESSIONID"));
        assertThat(CREATED_SESSIONS.get()).as("서버에서 생성된 HttpSession 수").isZero();
    }

    private HttpRequest.Builder get(String path) {
        return HttpRequest.newBuilder(uri(path)).GET();
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }

    private HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
        return client.send(request.timeout(Duration.ofSeconds(10)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<byte[]> sendBytes(HttpRequest.Builder request) throws Exception {
        return client.send(request.timeout(Duration.ofSeconds(10)).build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    private static String metaToken(String body) {
        Matcher matcher = META_TOKEN.matcher(body);
        assertThat(matcher.find()).as("렌더링된 CSRF 토큰").isTrue();
        return matcher.group(1);
    }

    private static String setCookie(HttpResponse<String> response, String name) {
        return response.headers().allValues("Set-Cookie").stream()
                .filter(value -> value.startsWith(name + "="))
                .findFirst()
                .orElseThrow(() -> new AssertionError(name + " Set-Cookie 없음"));
    }

    private static String cookieValue(String setCookie) {
        String pair = setCookie.split(";", 2)[0];
        return pair.substring(pair.indexOf('=') + 1);
    }

    /** 서버에서 HttpSession이 실제로 만들어지는지 센다(JSESSIONID 헤더와 별개로 확인). */
    @TestConfiguration(proxyBeanMethods = false)
    static class SessionCounter {

        @Bean
        HttpSessionListener manageTestSessionCounter() {
            return new HttpSessionListener() {
                @Override
                public void sessionCreated(HttpSessionEvent event) {
                    CREATED_SESSIONS.incrementAndGet();
                }
            };
        }
    }
}
