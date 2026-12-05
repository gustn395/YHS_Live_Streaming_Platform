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
import org.springframework.jdbc.core.JdbcTemplate;
import testsupport.AppIntegrationTest;

/**
 * BC-T050·BC-T051(실제 렌더링): 관리 화면 방송 수정·삭제를 실제 내장 Tomcat·Jasper에서 HTTP로 확인한다(BC-D042~BC-D044).
 * 폼 안 CSRF 숨김 필드로 실제 제출, 사용자 입력 이스케이프, 삭제 확인·버튼 복구 스크립트, 409·404 HTML 오류 화면을 본다.
 * 실제 클릭 동작은 브라우저 E2E(BC-T035) 범위다. 리다이렉트는 따라가지 않는다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AppIntegrationTest
@Import(ManageBroadcastEditRenderingIntegrationTest.SessionCounter.class)
class ManageBroadcastEditRenderingIntegrationTest {

    private static final String SID = "EdItDeLeTeReNdErInGtEsTsEsSiOnIdAbCdEfGhIjK";
    private static final String XSS = "\"><script>alert('x')</script>&";
    private static final String XSS_ESCAPED = "&#034;&gt;&lt;script&gt;alert(&#039;x&#039;)&lt;/script&gt;&amp;";
    private static final Pattern HIDDEN_CSRF = Pattern.compile(
            "<input type=\"hidden\" name=\"_csrf\" value=\"([^\"]+)\"");
    private static final String CONFLICT_MESSAGE = "방송 상태가 바뀌어 요청을 처리하지 못했습니다. 다시 확인해 주세요.";
    private static final AtomicInteger CREATED_SESSIONS = new AtomicInteger();

    @Value("${local.server.port}")
    private int port;

    @Autowired
    private AccessTokenIssuer issuer;

    @Autowired
    private LoginSessionStore sessions;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private JdbcTemplate jdbc;

    private final HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
    private long owner;
    private String accessCookie;
    private int pathSeq;

    @BeforeEach
    void login() {
        owner = jdbc.queryForObject("INSERT INTO members (username, password_hash, email, email_verified, nickname, "
                + "role, account_type, account_status, created_at, updated_at) VALUES ('owner01', 'x', "
                + "'owner01@example.com', true, '방송자', 'USER', 'LOCAL', 'ACTIVE', now(), now()) RETURNING id", Long.class);
        Instant expiresAt = Instant.now().plus(Duration.ofDays(7));
        sessions.create(new NewLoginSession(SID, owner, "e".repeat(64), expiresAt));
        accessCookie = AuthCookieNames.ACCESS_TOKEN + "=" + issuer.issue(owner, "USER", SID, expiresAt).value();
        CREATED_SESSIONS.set(0);
    }

    @AfterEach
    void clean() {
        redis.delete(redis.keys("auth:*"));
        jdbc.update("DELETE FROM broadcasts");
        jdbc.update("DELETE FROM members");
    }

    @Test
    void editFormRendersEscapedValuesCsrfFieldsStatusAndDeleteGuard() throws Exception {
        long id = insertBroadcast(XSS, "READY");

        HttpResponse<String> response = send(get(edit(id)).header("Cookie", accessCookie));

        assertThat(response.statusCode()).isEqualTo(200);
        String updateForm = formWithAction(response.body(), edit(id));
        assertThat(updateForm).containsPattern(HIDDEN_CSRF.pattern());
        assertThat(inputTag(updateForm, "title")).contains("required").doesNotContain("maxlength")
                .contains("value=\"" + XSS_ESCAPED + "\"");
        assertThat(updateForm).contains("<textarea").doesNotContain("maxlength");
        assertThat(response.body()).doesNotContain("<script>alert");
        assertThat(response.body()).contains("data-status=\"READY\"").contains("방송 준비");
        String deleteForm = formWithAction(response.body(), delete(id));
        assertThat(deleteForm).containsPattern(HIDDEN_CSRF.pattern()).contains("data-confirm-delete");
        assertThat(response.body()).contains("data-submit-once").contains("confirm(").contains("pageshow");
        assertNoSession(response);
    }

    @Test
    void liveBroadcastShowsDeletionNoticeInsteadOfDeleteForm() throws Exception {
        long id = insertBroadcast("방송 중", "LIVE");

        HttpResponse<String> response = send(get(edit(id)).header("Cookie", accessCookie));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).doesNotContain("action=\"" + delete(id) + "\"")
                .contains("data-delete-not-allowed").contains("방송 중");
    }

    @Test
    void updateSubmittedWithHiddenCsrfRedirectsAndListShowsResultAndEditLink() throws Exception {
        long id = insertBroadcast("기존", "READY");
        HttpResponse<String> page = send(get(edit(id)).header("Cookie", accessCookie));
        String cookies = accessCookie + "; XSRF-TOKEN=" + cookieValue(setCookie(page, "XSRF-TOKEN"));
        String token = hiddenCsrf(formWithAction(page.body(), edit(id)));

        HttpResponse<String> submitted = post(edit(id), cookies,
                "_csrf=" + encode(token) + "&title=" + encode("수정한 제목") + "&description=" + encode("설명"));

        assertThat(submitted.statusCode()).isEqualTo(303);
        assertThat(submitted.headers().firstValue("Location")).hasValueSatisfying(
                location -> assertThat(location).endsWith("/manage/broadcasts?result=updated"));
        assertThat(jdbc.queryForObject("SELECT title FROM broadcasts WHERE id = ?", String.class, id))
                .isEqualTo("수정한 제목");
        HttpResponse<String> list = send(get("/manage/broadcasts?result=updated").header("Cookie", cookies));
        assertThat(list.body()).contains("data-result=\"updated\"").contains("방송을 수정했습니다.")
                .contains("href=\"" + edit(id) + "\"");
        assertNoSession(submitted);
    }

    @Test
    void invalidUpdateRerendersEscapedInputWith400() throws Exception {
        long id = insertBroadcast("기존", "READY");
        HttpResponse<String> page = send(get(edit(id)).header("Cookie", accessCookie));
        String cookies = accessCookie + "; XSRF-TOKEN=" + cookieValue(setCookie(page, "XSRF-TOKEN"));
        String token = hiddenCsrf(formWithAction(page.body(), edit(id)));

        HttpResponse<String> response = post(edit(id), cookies,
                "_csrf=" + encode(token) + "&title=" + encode("   ") + "&description=" + encode(XSS));

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("data-field-error=\"title\"").contains(XSS_ESCAPED)
                .doesNotContain("<script>alert");
        assertThat(jdbc.queryForObject("SELECT title FROM broadcasts WHERE id = ?", String.class, id)).isEqualTo("기존");
    }

    @Test
    void deleteSubmittedWithHiddenCsrfRedirectsAndListShowsResult() throws Exception {
        long id = insertBroadcast("지울 방송", "ENDED");
        HttpResponse<String> page = send(get(edit(id)).header("Cookie", accessCookie));
        String cookies = accessCookie + "; XSRF-TOKEN=" + cookieValue(setCookie(page, "XSRF-TOKEN"));
        String token = hiddenCsrf(formWithAction(page.body(), delete(id)));

        HttpResponse<String> submitted = post(delete(id), cookies, "_csrf=" + encode(token));

        assertThat(submitted.statusCode()).isEqualTo(303);
        assertThat(submitted.headers().firstValue("Location")).hasValueSatisfying(
                location -> assertThat(location).endsWith("/manage/broadcasts?result=deleted"));
        HttpResponse<String> list = send(get("/manage/broadcasts?result=deleted").header("Cookie", cookies));
        assertThat(list.body()).contains("방송을 삭제했습니다.").doesNotContain("지울 방송");
    }

    @Test
    void directDeleteOfLiveBroadcastRendersConflictErrorPage() throws Exception {
        long id = insertBroadcast("방송 중", "LIVE");
        HttpResponse<String> page = send(get(edit(id)).header("Cookie", accessCookie));
        String cookies = accessCookie + "; XSRF-TOKEN=" + cookieValue(setCookie(page, "XSRF-TOKEN"));
        String token = hiddenCsrf(formWithAction(page.body(), edit(id)));

        HttpResponse<String> response = post(delete(id), cookies, "_csrf=" + encode(token));

        assertErrorPage(response, 409);
        assertThat(response.body()).contains(CONFLICT_MESSAGE).doesNotContain("BROADCAST_DELETE_NOT_ALLOWED");
        assertThat(jdbc.queryForObject("SELECT deleted_at IS NULL FROM broadcasts WHERE id = ?", Boolean.class, id))
                .isTrue();
    }

    @Test
    void invalidIdRendersNotFoundErrorPageInsteadOfServerError() throws Exception {
        for (String invalid : new String[] {"abc", "1.5", "0", "-3", "9223372036854775808"}) {
            assertErrorPage(send(get("/manage/broadcasts/" + invalid + "/edit").header("Cookie", accessCookie)), 404);
        }
    }

    // ---- 도우미 ----

    private void assertErrorPage(HttpResponse<String> response, int status) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).startsWith("text/html"));
        assertThat(response.body()).contains("data-error-status=\"" + status + "\"");
        assertThat(response.body().split("data-layout=\"manage\"", -1)).hasSize(2);
        assertNoSession(response);
    }

    private long insertBroadcast(String title, String status) {
        return jdbc.queryForObject("""
                INSERT INTO broadcasts (owner_id, title, stream_path_id, status, active_stream_session_id,
                    started_at, interrupted_at, reconnect_deadline_at, ended_at, version, created_at, updated_at)
                SELECT ?, ?, ?, s, CASE WHEN s = 'READY' THEN NULL ELSE gen_random_uuid() END,
                       CASE WHEN s = 'READY' THEN NULL ELSE t END,
                       CASE WHEN s = 'INTERRUPTED' THEN t + interval '1 second' END,
                       CASE WHEN s = 'INTERRUPTED' THEN t + interval '181 seconds' END,
                       CASE WHEN s = 'ENDED' THEN t + interval '1 second' END,
                       0, t, t
                FROM (SELECT ?::varchar AS s, now() AS t) x
                RETURNING id
                """, Long.class, owner, title, String.format("%032d", ++pathSeq), status);
    }

    private static String edit(long id) {
        return "/manage/broadcasts/" + id + "/edit";
    }

    private static String delete(long id) {
        return "/manage/broadcasts/" + id + "/delete";
    }

    private HttpResponse<String> post(String path, String cookies, String body) throws Exception {
        return send(HttpRequest.newBuilder(uri(path))
                .header("Cookie", cookies)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body)));
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static String formWithAction(String body, String action) {
        Matcher matcher = Pattern.compile("<form\\b[^>]*action=\"" + Pattern.quote(action) + "\"[^>]*>(.*?)</form>",
                Pattern.DOTALL).matcher(body);
        assertThat(matcher.find()).as("action=%s 폼", action).isTrue();
        return matcher.group();
    }

    private static String inputTag(String form, String name) {
        Matcher matcher = Pattern.compile("<input\\b[^>]*name=\"" + name + "\"[^>]*>").matcher(form);
        assertThat(matcher.find()).as("input " + name).isTrue();
        return matcher.group();
    }

    private static String hiddenCsrf(String form) {
        Matcher matcher = HIDDEN_CSRF.matcher(form);
        assertThat(matcher.find()).as("폼 안 CSRF 숨김 필드").isTrue();
        return matcher.group(1);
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
        HttpSessionListener editRenderingSessionCounter() {
            return new HttpSessionListener() {
                @Override
                public void sessionCreated(HttpSessionEvent event) {
                    CREATED_SESSIONS.incrementAndGet();
                }
            };
        }
    }
}
