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
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
 * BC-T047·BC-T048: 관리 화면 방송 등록·내 방송 목록을 실제 내장 Tomcat·Jasper에서 HTTP로 확인한다(BC-D037~BC-D041).
 * 폼 안 CSRF 숨김 필드로 실제 제출이 되는지(BC-T044 이월), 사용자 입력이 실제 JSP 출력에서 이스케이프되는지(BC-T046 이월)를
 * 본다. 리다이렉트는 따라가지 않는다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AppIntegrationTest
@Import(ManageBroadcastRenderingIntegrationTest.SessionCounter.class)
class ManageBroadcastRenderingIntegrationTest {

    private static final String SID = "BrOaDcAsTmAnAgEtEsTsEsSiOnIdAbCdEfGhIjKlMnO";
    private static final String XSS = "\"><script>alert('x')</script>&";
    private static final String XSS_ESCAPED = "&#034;&gt;&lt;script&gt;alert(&#039;x&#039;)&lt;/script&gt;&amp;";
    private static final Pattern FORM = Pattern.compile("<form\\b[^>]*>(.*?)</form>", Pattern.DOTALL);
    private static final Pattern HIDDEN_MEMBER = Pattern.compile(
            "<input type=\"hidden\" name=\"expectedMemberId\" value=\"([0-9]+)\">");
    private static final Pattern HIDDEN_CSRF = Pattern.compile(
            "<input type=\"hidden\" name=\"_csrf\" value=\"([^\"]+)\"");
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
        owner = insertMember("owner01", "방송자");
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

    // ---- BC-T047 등록 ----

    @Test
    void newFormRendersCsrfFieldInsideFormRequiredTitleAndSubmitGuard() throws Exception {
        HttpResponse<String> response = send(get("/manage/broadcasts/new").header("Cookie", accessCookie));

        assertThat(response.statusCode()).isEqualTo(200);
        String form = form(response.body());
        assertThat(form).containsPattern(HIDDEN_CSRF.pattern());
        assertThat(hiddenMember(response.body())).isEqualTo(String.valueOf(owner)); // BC-T080, BC-D077 (2)
        assertThat(inputTag(form, "title")).contains("required").doesNotContain("maxlength");
        assertThat(form).contains("<textarea").contains("name=\"description\"").doesNotContain("maxlength");
        assertThat(response.body()).contains("data-submit-once").contains("<script>").contains("pageshow");
        assertNoSession(response);
    }

    @Test
    void formHiddenCsrfFieldSubmitsAndPrgShowsCreatedResult() throws Exception {
        HttpResponse<String> page = send(get("/manage/broadcasts/new").header("Cookie", accessCookie));
        String cookies = accessCookie + "; XSRF-TOKEN=" + cookieValue(setCookie(page, "XSRF-TOKEN"));

        HttpResponse<String> submitted = submit(cookies, formFields(hiddenCsrf(page.body()), hiddenMember(page.body()), "개발 라이브", "설명"));

        assertThat(submitted.statusCode()).isEqualTo(303);
        assertThat(submitted.headers().firstValue("Location")).hasValueSatisfying(
                location -> assertThat(location).endsWith("/manage/broadcasts?result=created"));
        assertThat(jdbc.queryForObject("SELECT owner_id FROM broadcasts", Long.class)).isEqualTo(owner);

        HttpResponse<String> landed = send(get("/manage/broadcasts?result=created").header("Cookie", cookies));
        assertThat(landed.statusCode()).isEqualTo(200);
        assertThat(landed.body()).contains("data-result=\"created\"").contains("방송을 등록했습니다.")
                .contains("개발 라이브");
        assertNoSession(submitted);
        assertNoSession(landed);
    }

    @Test
    void invalidSubmissionRerendersWith400KeepingEscapedInputAndMessages() throws Exception {
        HttpResponse<String> page = send(get("/manage/broadcasts/new").header("Cookie", accessCookie));
        String cookies = accessCookie + "; XSRF-TOKEN=" + cookieValue(setCookie(page, "XSRF-TOKEN"));

        HttpResponse<String> response = submit(cookies,
                formFields(hiddenCsrf(page.body()), hiddenMember(page.body()), XSS, XSS + "가".repeat(500)));

        assertThat(response.statusCode()).isEqualTo(400);
        String form = form(response.body());
        assertThat(inputTag(form, "title")).contains("value=\"" + XSS_ESCAPED + "\"");
        assertThat(form).contains(">" + XSS_ESCAPED + "가".repeat(500) + "</textarea>");
        assertThat(response.body()).doesNotContain("<script>alert").contains("설명은 500자 이하");
        assertThat(form).containsPattern(HIDDEN_CSRF.pattern());
        assertThat(hiddenMember(response.body())).isEqualTo(String.valueOf(owner));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM broadcasts", Integer.class)).isZero();
        assertNoSession(response);
    }

    @Test
    void otherMembersHiddenIdGetsConflictPageWithoutEchoingInput() throws Exception { // BC-T080, BC-D077 (2)
        long other = insertMember("other01", "다른 회원");
        HttpResponse<String> page = send(get("/manage/broadcasts/new").header("Cookie", accessCookie));
        String cookies = accessCookie + "; XSRF-TOKEN=" + cookieValue(setCookie(page, "XSRF-TOKEN"));

        HttpResponse<String> response = submit(cookies,
                formFields(hiddenCsrf(page.body()), String.valueOf(other), XSS, "설명 입력값"));

        assertThat(response.statusCode()).isEqualTo(409);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).startsWith("text/html"));
        assertThat(response.body()).contains("data-error-status=\"409\"")
                .contains("다른 계정으로 로그인되어 방송을 등록하지 않았습니다. 등록 화면을 다시 열어 주세요.")
                .doesNotContain("방송 상태가 바뀌어") // BC-D044 문구와 다르다
                .doesNotContain(XSS_ESCAPED).doesNotContain("설명 입력값").doesNotContain("name=\"title\"");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM broadcasts", Integer.class)).isZero();
        assertNoSession(response);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "abc", "1.5"})
    void malformedHiddenIdGetsBadRequestPageWithoutEchoingInput(String hidden) throws Exception { // BC-T080
        HttpResponse<String> page = send(get("/manage/broadcasts/new").header("Cookie", accessCookie));
        String cookies = accessCookie + "; XSRF-TOKEN=" + cookieValue(setCookie(page, "XSRF-TOKEN"));

        HttpResponse<String> response = submit(cookies, formFields(hiddenCsrf(page.body()), hidden, XSS, "설명 입력값"));

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("data-error-status=\"400\"").contains("요청을 처리하지 못했습니다")
                .doesNotContain(XSS_ESCAPED).doesNotContain("설명 입력값").doesNotContain("name=\"title\"");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM broadcasts", Integer.class)).isZero();
        assertNoSession(response);
    }

    @Test
    void blankTitleShowsTitleMessage() throws Exception {
        HttpResponse<String> page = send(get("/manage/broadcasts/new").header("Cookie", accessCookie));
        String cookies = accessCookie + "; XSRF-TOKEN=" + cookieValue(setCookie(page, "XSRF-TOKEN"));

        HttpResponse<String> response = submit(cookies, formFields(hiddenCsrf(page.body()), hiddenMember(page.body()), "   ", ""));

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("제목은 1~150자");
    }

    @Test
    void submissionWithoutFormTokenIsForbiddenErrorPage() throws Exception {
        HttpResponse<String> page = send(get("/manage/broadcasts/new").header("Cookie", accessCookie));
        String cookies = accessCookie + "; XSRF-TOKEN=" + cookieValue(setCookie(page, "XSRF-TOKEN"));

        HttpResponse<String> response = submit(cookies, "title=" + encode("제목"));

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(response.body()).contains("data-error-status=\"403\"");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM broadcasts", Integer.class)).isZero();
    }

    @Test
    void tamperedFormTokenIsForbiddenErrorPageWithoutSaving() throws Exception {
        HttpResponse<String> page = send(get("/manage/broadcasts/new").header("Cookie", accessCookie));
        String cookies = accessCookie + "; XSRF-TOKEN=" + cookieValue(setCookie(page, "XSRF-TOKEN"));
        String token = hiddenCsrf(page.body());
        String tampered = (token.charAt(0) == 'A' ? 'B' : 'A') + token.substring(1);

        HttpResponse<String> response = submit(cookies, formFields(tampered, hiddenMember(page.body()), "제목", ""));

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(response.body()).contains("data-error-status=\"403\"");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM broadcasts", Integer.class)).isZero();
        assertNoSession(response);
    }

    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "DISABLED", "WITHDRAWN"})
    void inactiveOwnerWithLiveSessionGetsForbiddenErrorPageWithoutSaving(String accountStatus) throws Exception { // BC-T070
        HttpResponse<String> page = send(get("/manage/broadcasts/new").header("Cookie", accessCookie));
        String cookies = accessCookie + "; XSRF-TOKEN=" + cookieValue(setCookie(page, "XSRF-TOKEN"));
        // 로그인 세션은 그대로 둔다: 생성 판정은 세션 폐기 성공 여부와 독립이다(BC-D068 (3))
        if ("WITHDRAWN".equals(accountStatus)) { // MB-D045 ③: 탈퇴 행의 필수 열 상태
            jdbc.update("UPDATE members SET account_status = 'WITHDRAWN', username = NULL, password_hash = NULL, "
                    + "email = 'withdrawn-' || id || '@withdrawn.invalid', email_verified = false WHERE id = ?", owner);
        } else {
            jdbc.update("UPDATE members SET account_status = ? WHERE id = ?", accountStatus, owner);
        }

        HttpResponse<String> response = submit(cookies, formFields(hiddenCsrf(page.body()), hiddenMember(page.body()), "제목", ""));

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).startsWith("text/html"));
        assertThat(response.body()).contains("data-error-status=\"403\"");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM broadcasts", Integer.class)).isZero();
        assertNoSession(response);
    }

    @Test
    void shareLockTimeoutGetsConflictErrorPageWithoutSaving() throws Exception { // BC-T073 관리 화면(BC-D069 (1))
        HttpResponse<String> page = send(get("/manage/broadcasts/new").header("Cookie", accessCookie));
        String cookies = accessCookie + "; XSRF-TOKEN=" + cookieValue(setCookie(page, "XSRF-TOKEN"));

        // 다른 연결이 회원 행을 FOR UPDATE로 쥔 동안 제출하면 공유 잠금이 member lock_timeout(기본 3초)을 넘긴다
        try (Connection holder = jdbc.getDataSource().getConnection()) {
            holder.setAutoCommit(false);
            try (PreparedStatement lock = holder.prepareStatement("SELECT id FROM members WHERE id = ? FOR UPDATE")) {
                lock.setLong(1, owner);
                lock.executeQuery().close();
            }
            HttpResponse<String> response = submit(cookies, formFields(hiddenCsrf(page.body()), hiddenMember(page.body()), "제목", ""));
            holder.rollback();

            assertThat(response.statusCode()).isEqualTo(409);
            assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                    type -> assertThat(type).startsWith("text/html"));
            assertThat(response.body()).contains("data-error-status=\"409\"");
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM broadcasts", Integer.class)).isZero();
    }

    // ---- BC-T048 내 방송 목록 ----

    @Test
    void listShowsOnlyOwnUndeletedBroadcastsWithStatusLabelsAndSeoulTime() throws Exception {
        long other = insertMember("other01", "다른 회원");
        insertBroadcast(owner, "준비 방송", "READY", "2026-12-04 15:30:00+00");
        insertBroadcast(owner, "라이브 방송", "LIVE", "2026-12-04 15:31:00+00");
        insertBroadcast(owner, "중단 방송", "INTERRUPTED", "2026-12-04 15:32:00+00");
        insertBroadcast(owner, XSS, "ENDED", "2026-12-04 15:33:00+00");
        long deleted = insertBroadcast(owner, "삭제 방송", "READY", "2026-12-04 15:34:00+00");
        jdbc.update("UPDATE broadcasts SET deleted_at = now() WHERE id = ?", deleted);
        insertBroadcast(other, "남의 방송", "READY", "2026-12-04 15:35:00+00");

        HttpResponse<String> response = send(get("/manage/broadcasts").header("Cookie", accessCookie));

        assertThat(response.statusCode()).isEqualTo(200);
        String body = response.body();
        assertThat(body).doesNotContain("삭제 방송").doesNotContain("남의 방송").doesNotContain("<script>alert")
                .contains(XSS_ESCAPED);
        assertThat(body).containsSubsequence(XSS_ESCAPED, "방송 종료", "중단 방송", "재연결 대기", "라이브 방송", "방송 중",
                "준비 방송", "방송 준비");
        assertThat(body).contains("<time datetime=\"2026-12-04T15:30:00Z\">2026-12-05 00:30</time>");
        assertThat(body).contains("href=\"/manage/broadcasts/new\"");
        assertNoSession(response);
    }

    @Test
    void listShowsStudioLinkOnlyForReadyAndInterruptedBroadcasts() throws Exception { // BC-D074, BC-D076
        long ready = insertBroadcast(owner, "준비 방송", "READY", "2026-12-04 15:30:00+00");
        insertBroadcast(owner, "라이브 방송", "LIVE", "2026-12-04 15:31:00+00");
        long interrupted = insertBroadcast(owner, "중단 방송", "INTERRUPTED", "2026-12-04 15:32:00+00");
        insertBroadcast(owner, "종료 방송", "ENDED", "2026-12-04 15:33:00+00");

        String body = send(get("/manage/broadcasts").header("Cookie", accessCookie)).body();

        assertThat(body).contains("라이브 방송", "중단 방송", "종료 방송")
                .containsOnlyOnce("<a href=\"/app/broadcasts/" + ready + "/studio\">방송하기</a>")
                .containsOnlyOnce("<a href=\"/app/broadcasts/" + interrupted + "/studio\">다시 연결</a>");
        assertThat(body.split("/studio", -1)).hasSize(3); // 스튜디오 링크는 위 두 개뿐이다(LIVE·ENDED 없음)
    }

    @Test
    void listShowsRecordingManagementLinkOnlyForEndedBroadcasts() throws Exception { // BC-D086
        insertBroadcast(owner, "준비 방송", "READY", "2026-12-04 15:30:00+00");
        insertBroadcast(owner, "라이브 방송", "LIVE", "2026-12-04 15:31:00+00");
        insertBroadcast(owner, "중단 방송", "INTERRUPTED", "2026-12-04 15:32:00+00");
        long ended = insertBroadcast(owner, "종료 방송", "ENDED", "2026-12-04 15:33:00+00");

        String body = send(get("/manage/broadcasts").header("Cookie", accessCookie)).body();

        assertThat(body).contains("준비 방송", "라이브 방송", "중단 방송", "종료 방송")
                .containsOnlyOnce("<a href=\"/broadcasts/" + ended + "\">녹화 관리</a>")
                .containsOnlyOnce("녹화 관리");
    }

    @Test
    void listPagesByTwentyAndNormalizesInvalidPages() throws Exception {
        for (int i = 0; i < 21; i++) {
            insertBroadcast(owner, String.format("방송-%02d", i), "READY",
                    String.format("2026-12-04 10:%02d:00+00", i));
        }

        String first = send(get("/manage/broadcasts").header("Cookie", accessCookie)).body();
        assertThat(first).contains("방송-20").contains("방송-01").doesNotContain("방송-00")
                .contains("href=\"/manage/broadcasts?page=2\"");
        String second = send(get("/manage/broadcasts?page=2").header("Cookie", accessCookie)).body();
        assertThat(second).contains("방송-00").doesNotContain("방송-01")
                .contains("href=\"/manage/broadcasts?page=1\"");

        for (String page : new String[] {"abc", "0", "-3", "99999999999", "2147483647"}) {
            HttpResponse<String> normalized = send(get("/manage/broadcasts?page=" + page)
                    .header("Cookie", accessCookie));
            assertThat(normalized.statusCode()).as("page=" + page).isEqualTo(200);
            assertThat(normalized.body()).as("page=" + page).contains("방송-20");
        }

        // 0부터인 offset (page−1)×20이 Integer.MAX_VALUE 안인 마지막 page는 그대로(빈 목록 안내), 한 칸 넘으면 첫 페이지(BC-D041)
        HttpResponse<String> maxInRange = send(get("/manage/broadcasts?page=107374183").header("Cookie", accessCookie));
        assertThat(maxInRange.statusCode()).isEqualTo(200);
        assertThat(maxInRange.body()).contains("data-empty-page").doesNotContain("방송-20");
        HttpResponse<String> overOffset = send(get("/manage/broadcasts?page=107374184").header("Cookie", accessCookie));
        assertThat(overOffset.statusCode()).isEqualTo(200);
        assertThat(overOffset.body()).contains("방송-20").doesNotContain("data-empty-page");

        HttpResponse<String> beyond = send(get("/manage/broadcasts?page=5").header("Cookie", accessCookie));
        assertThat(beyond.statusCode()).isEqualTo(200);
        assertThat(beyond.body()).doesNotContain("방송-").contains("data-empty-page")
                .contains("href=\"/manage/broadcasts?page=1\"");
    }

    @Test
    void unknownResultIsIgnoredAndHomeLinksToList() throws Exception {
        HttpResponse<String> list = send(get("/manage/broadcasts?result=%3Cb%3Ex").header("Cookie", accessCookie));
        assertThat(list.statusCode()).isEqualTo(200);
        assertThat(list.body()).doesNotContain("data-result").doesNotContain("<b>x");

        HttpResponse<String> home = send(get("/manage").header("Cookie", accessCookie));
        assertThat(home.body()).contains("href=\"/manage/broadcasts\"");
    }

    // ---- 도우미 ----

    private long insertMember(String username, String nickname) {
        return jdbc.queryForObject("INSERT INTO members (username, password_hash, email, email_verified, nickname, role, "
                + "account_type, account_status, created_at, updated_at) VALUES (?, 'x', ?, true, ?, 'USER', 'LOCAL', "
                + "'ACTIVE', now(), now()) RETURNING id", Long.class, username, username + "@example.com", nickname);
    }

    /** 도메인을 거치지 않는 방송 Fixture(BC-D014). 상태별 필수 열을 채운다(BC-D022). */
    private long insertBroadcast(long ownerId, String title, String status, String createdAt) {
        return jdbc.queryForObject("""
                INSERT INTO broadcasts (owner_id, title, stream_path_id, status, active_stream_session_id,
                    started_at, interrupted_at, reconnect_deadline_at, ended_at, version, created_at, updated_at)
                SELECT ?, ?, ?, s, CASE WHEN s = 'READY' THEN NULL ELSE gen_random_uuid() END,
                       CASE WHEN s = 'READY' THEN NULL ELSE t END,
                       CASE WHEN s = 'INTERRUPTED' THEN t + interval '1 second' END,
                       CASE WHEN s = 'INTERRUPTED' THEN t + interval '181 seconds' END,
                       CASE WHEN s = 'ENDED' THEN t + interval '1 second' END,
                       0, t, t
                FROM (SELECT ?::varchar AS s, ?::timestamptz AS t) x
                RETURNING id
                """, Long.class, ownerId, title, String.format("%032d", ++pathSeq), status, createdAt);
    }

    private HttpResponse<String> submit(String cookies, String body) throws Exception {
        return send(HttpRequest.newBuilder(uri("/manage/broadcasts"))
                .header("Cookie", cookies)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body)));
    }

    private static String formFields(String csrf, String expectedMemberId, String title, String description) {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("_csrf", csrf);
        fields.put("expectedMemberId", expectedMemberId);
        fields.put("title", title);
        fields.put("description", description);
        return fields.entrySet().stream().map(e -> e.getKey() + "=" + encode(e.getValue()))
                .collect(Collectors.joining("&"));
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static String form(String body) {
        Matcher matcher = FORM.matcher(body);
        assertThat(matcher.find()).as("렌더링된 form").isTrue();
        return matcher.group();
    }

    private static String inputTag(String form, String name) {
        Matcher matcher = Pattern.compile("<input\\b[^>]*name=\"" + name + "\"[^>]*>").matcher(form);
        assertThat(matcher.find()).as("input " + name).isTrue();
        return matcher.group();
    }

    /** 폼 안 숨김 필드의 값(HTML 엔티티 없음: XOR 토큰은 Base64 URL 문자만 쓴다). */
    /** 등록 폼이 그린 예상 memberId 숨은 필드 값(BC-D077 (2)). */
    private static String hiddenMember(String body) {
        Matcher matcher = HIDDEN_MEMBER.matcher(form(body));
        assertThat(matcher.find()).as("폼 안 예상 memberId 숨은 필드").isTrue();
        return matcher.group(1);
    }

    private static String hiddenCsrf(String body) {
        Matcher matcher = HIDDEN_CSRF.matcher(form(body));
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
        HttpSessionListener broadcastManageTestSessionCounter() {
            return new HttpSessionListener() {
                @Override
                public void sessionCreated(HttpSessionEvent event) {
                    CREATED_SESSIONS.incrementAndGet();
                }
            };
        }
    }
}
