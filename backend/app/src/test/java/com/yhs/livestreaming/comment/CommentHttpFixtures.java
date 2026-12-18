package com.yhs.livestreaming.comment;

import com.jayway.jsonpath.JsonPath;
import com.yhs.livestreaming.global.auth.AuthCookieNames;
import com.yhs.livestreaming.global.auth.AuthenticatedMember;
import com.yhs.livestreaming.global.security.jwt.AccessTokenIssuer;
import com.yhs.livestreaming.member.app.session.LoginSessionStore;
import com.yhs.livestreaming.member.app.session.NewLoginSession;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import testsupport.RealCsrf;

/**
 * CM-W06 통합 테스트의 공통 준비(CM-D026). 실제 포트로 요청하고, 인증은 실제 발급기·로그인 세션 저장소로 만든 Access 쿠키와 실제
 * CSRF 발급 API의 토큰으로 한다(인증 객체 주입 없음). 데이터는 도메인을 거치지 않고 넣고, 각 테스트가 끝나면 지운다.
 */
final class CommentHttpFixtures {

    /** 이 헤더 값으로 서버 스레드가 어느 멈춤 지점({@link RaceGates})을 쓸지 고른다. 운영 코드는 이 헤더를 읽지 않는다. */
    static final String GATE_HEADER = "X-Test-Gate";
    /** 요청·대기·스레드 종료의 상한(CM-D026 (2)). */
    static final Duration WAIT = Duration.ofSeconds(10);
    /** {@link #commitWithin}이 제한 시간을 넘긴 뒤 상대 쪽 스레드의 실제 종료를 기다리는 추가 시간. */
    static final Duration TERMINATION_GRACE = Duration.ofSeconds(3);

    private static final SecureRandom RANDOM = new SecureRandom();

    private final int port;
    private final JdbcTemplate jdbc;
    private final AccessTokenIssuer issuer;
    private final LoginSessionStore sessions;
    private final StringRedisTemplate redis;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(WAIT).build();
    private final String csrf;
    private final List<CompletableFuture<Response>> pending = new CopyOnWriteArrayList<>();
    private int sequence;

    CommentHttpFixtures(int port, JdbcTemplate jdbc, AccessTokenIssuer issuer, LoginSessionStore sessions,
                        StringRedisTemplate redis) throws Exception {
        this.port = port;
        this.jdbc = jdbc;
        this.issuer = issuer;
        this.sessions = sessions;
        this.redis = redis;
        this.csrf = issueCsrf();
    }

    void cleanUp() {
        jdbc.update("DELETE FROM chat_messages");
        jdbc.update("DELETE FROM comments");
        jdbc.update("DELETE FROM broadcasts");
        jdbc.update("DELETE FROM member_admin_actions");
        jdbc.update("DELETE FROM members");
        redis.delete(redis.keys("auth:*"));
    }

    // ---- 데이터 ----

    long member(String username, String role, String passwordHash) {
        return jdbc.queryForObject("INSERT INTO members (username, password_hash, email, email_verified, nickname, role, "
                + "account_type, account_status, created_at, updated_at) VALUES (?, ?, ?, true, ?, ?, 'LOCAL', 'ACTIVE', "
                + "now(), now()) RETURNING id", Long.class, username, passwordHash, username + "@example.com",
                "닉" + username, role);
    }

    long member(String username) {
        return member(username, "USER", "x");
    }

    String accountStatus(long memberId) {
        return jdbc.queryForObject("SELECT account_status FROM members WHERE id = ?", String.class, memberId);
    }

    /** 삭제되지 않은 방송(도메인을 거치지 않는 Fixture, BC-D014). */
    long broadcast(long ownerId, String status) {
        return jdbc.queryForObject("""
                INSERT INTO broadcasts (owner_id, title, stream_path_id, status, active_stream_session_id, started_at,
                    interrupted_at, reconnect_deadline_at, ended_at, deleted_at, version, created_at, updated_at)
                SELECT ?, '방송', ?, s, CASE WHEN s = 'READY' THEN NULL ELSE gen_random_uuid() END,
                       CASE WHEN s = 'READY' THEN NULL ELSE t END,
                       CASE WHEN s = 'INTERRUPTED' THEN t + interval '1 second' END,
                       CASE WHEN s = 'INTERRUPTED' THEN now() + interval '1 hour' END,
                       CASE WHEN s = 'ENDED' THEN t + interval '1 second' END,
                       NULL, 0, now(), now()
                FROM (SELECT ?::varchar AS s, now() - interval '1 hour' AS t) x
                RETURNING id
                """, Long.class, ownerId, String.format("%032d", ++sequence), status);
    }

    boolean broadcastDeleted(long broadcastId) {
        return jdbc.queryForObject("SELECT deleted_at IS NOT NULL FROM broadcasts WHERE id = ?", Boolean.class,
                broadcastId);
    }

    long comment(long broadcastId, long authorId, String content, Duration age) {
        return jdbc.queryForObject("INSERT INTO comments (broadcast_id, author_id, content, version, created_at, "
                + "updated_at) VALUES (?, ?, ?, 0, now() - ?::interval, now() - ?::interval) RETURNING id", Long.class,
                broadcastId, authorId, content, age.toSeconds() + " seconds", age.toSeconds() + " seconds");
    }

    long comment(long broadcastId, long authorId, String content) {
        return comment(broadcastId, authorId, content, Duration.ofHours(1));
    }

    long commentCount() {
        return jdbc.queryForObject("SELECT count(*) FROM comments", Long.class);
    }

    /** 행 전체와 xmin. PostgreSQL은 UPDATE마다 xmin을 바꾸므로 같으면 UPDATE가 없었거나 롤백됐다. */
    Map<String, Object> row(long commentId) {
        return jdbc.queryForMap("SELECT *, xmin::text AS row_version FROM comments WHERE id = ?", commentId);
    }

    // ---- 인증 ----

    /** 로그인 결과. {@code sessionId}는 탈퇴처럼 현재 회원을 요구하는 서비스에 넘긴다. */
    record Login(long memberId, String role, String sessionId, String accessToken) {
        AuthenticatedMember me() {
            return new AuthenticatedMember(memberId, role, sessionId);
        }
    }

    /** 일반 회원의 로그인 세션(하루 유효)과 Access Token을 실제 저장소·발급기로 만든다. */
    Login login(long memberId) {
        String sid = Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes(32));
        Instant expiresAt = Instant.now().plus(Duration.ofDays(1));
        sessions.create(new NewLoginSession(sid, memberId, HexFormat.of().formatHex(randomBytes(32)), expiresAt));
        return new Login(memberId, "USER", sid, issuer.issue(memberId, "USER", sid, expiresAt).value());
    }

    private static byte[] randomBytes(int size) {
        byte[] bytes = new byte[size];
        RANDOM.nextBytes(bytes);
        return bytes;
    }

    private String issueCsrf() throws Exception {
        HttpResponse<String> response = http.send(HttpRequest.newBuilder(uri("/api/v1/auth/csrf")).timeout(WAIT)
                .GET().build(), HttpResponse.BodyHandlers.ofString());
        return response.headers().allValues("Set-Cookie").stream()
                .filter(value -> value.startsWith(RealCsrf.COOKIE + "="))
                .map(value -> value.substring(RealCsrf.COOKIE.length() + 1).split(";", 2)[0])
                .filter(value -> !value.isBlank())
                .findFirst().orElseThrow(() -> new AssertionError("CSRF 쿠키를 받지 못했다"));
    }

    // ---- 요청 ----

    record Response(int status, String body) {
        String code() {
            return JsonPath.read(body, "$.code");
        }
    }

    private static String createBody(long expectedMemberId, String content) {
        return "{\"content\":\"" + content + "\",\"expectedMemberId\":" + expectedMemberId + "}";
    }

    private static String editBody(String content) {
        return "{\"content\":\"" + content + "\"}";
    }

    HttpRequest create(long broadcastId, String accessToken, long expectedMemberId, String content, String gate) {
        return request("POST", "/api/v1/broadcasts/" + broadcastId + "/comments", createBody(expectedMemberId, content),
                accessToken, gate);
    }

    HttpRequest list(long broadcastId, String gate) {
        return request("GET", "/api/v1/broadcasts/" + broadcastId + "/comments", null, null, gate);
    }

    HttpRequest edit(long broadcastId, long commentId, String accessToken, String content, String gate) {
        return request("PATCH", "/api/v1/broadcasts/" + broadcastId + "/comments/" + commentId, editBody(content),
                accessToken, gate);
    }

    HttpRequest delete(long broadcastId, long commentId, String accessToken, String gate) {
        return request("DELETE", "/api/v1/broadcasts/" + broadcastId + "/comments/" + commentId, null, accessToken,
                gate);
    }

    /** {@code accessToken}이 null이면 비로그인이다. 상태 변경 요청에는 실제 CSRF 토큰을 쿠키와 헤더로 붙인다(G-D014). */
    HttpRequest request(String method, String path, String json, String accessToken, String gate) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri(path)).timeout(WAIT);
        String cookie = RealCsrf.COOKIE + "=" + csrf;
        if (accessToken != null) {
            cookie += "; " + AuthCookieNames.ACCESS_TOKEN + "=" + accessToken;
        }
        builder.header("Cookie", cookie);
        if (!"GET".equals(method)) {
            builder.header(RealCsrf.HEADER, csrf);
        }
        if (gate != null) {
            builder.header(GATE_HEADER, gate);
        }
        if (json != null) {
            builder.header("Content-Type", "application/json");
        }
        return builder.method(method, json == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8)).build();
    }

    Response send(HttpRequest request) throws Exception {
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        return new Response(response.statusCode(), response.body());
    }

    CompletableFuture<Response> sendAsync(HttpRequest request) {
        CompletableFuture<Response> future = http.sendAsync(request,
                        HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
                .thenApply(response -> new Response(response.statusCode(), response.body()));
        pending.add(future);
        return future;
    }

    static Response await(CompletableFuture<Response> future) throws Exception {
        return future.get(WAIT.toSeconds(), TimeUnit.SECONDS);
    }

    /** 정리 전에 보낸 요청이 모두 끝나기를 기다린다(게이트는 먼저 풀어야 한다). 끝나지 않은 요청은 취소한다. */
    void awaitPending() {
        for (CompletableFuture<Response> future : pending) {
            try {
                future.get(WAIT.toSeconds(), TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                future.cancel(true);
            } catch (ExecutionException | TimeoutException | CancellationException e) {
                future.cancel(true);
            }
        }
        pending.clear();
    }

    /**
     * 요청이 멈춘 동안 상대 쪽 변경을 별도 스레드에서 커밋한다. 별도 스레드라 테스트 스레드의 트랜잭션에 묶이지 않는다.
     * {@link #WAIT} 안에 끝나지 않으면 실패한다(CM-D026 (2)). 실패하기 전에 {@code onTimeout}으로 아직 멈춰 있는 요청이 있으면 먼저 푼다.
     * 그 요청이 쥔 자원을 기다리던 커밋이 끝날 기회를 주기 위해서다. 서버 쪽 게이트는 먼저 대기를 시작하므로 자기 제한 시간으로 이미
     * 끝났을 수 있고, 그때 이 해제는 효과가 없다. 그다음 interrupt하고 {@link #TERMINATION_GRACE} 동안 스레드가 실제로 끝났는지
     * ({@link Thread#isAlive()}) 확인해 실패 메시지에 적는다. 취소 요청은 종료로 보지 않는다. 추가 대기 중 작업이 예외로 끝났으면 그 예외를
     * suppressed로 붙인다.
     */
    static void commitWithin(Runnable change, Runnable onTimeout) {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread worker = new Thread(() -> {
            try {
                change.run();
            } catch (Throwable t) {
                failure.set(t);
            }
        }, "comment-race-commit");
        worker.setDaemon(true); // 끝내 멈춘 경우에도 테스트 JVM 종료를 막지 않는다
        worker.start();
        try {
            worker.join(WAIT.toMillis());
            if (worker.isAlive()) {
                try {
                    onTimeout.run();
                } finally {
                    worker.interrupt();
                    worker.join(TERMINATION_GRACE.toMillis());
                }
                AssertionError timeout = new AssertionError("상대 쪽 커밋 대기 초과(" + WAIT.toSeconds() + "초). "
                        + (worker.isAlive()
                                ? "상대 쪽 작업 종료 미확인(추가 " + TERMINATION_GRACE.toSeconds() + "초 대기 뒤에도 실행 중)"
                                : "상대 쪽 작업은 추가 대기 안에 끝났다"));
                if (failure.get() != null) {
                    timeout.addSuppressed(failure.get()); // 추가 대기 중 작업이 예외로 끝났으면 그 원인을 남긴다
                }
                throw timeout;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            worker.interrupt();
            throw new AssertionError("상대 쪽 커밋을 기다리다 중단됐다", e);
        }
        Throwable thrown = failure.get();
        if (thrown instanceof RuntimeException runtime) {
            throw runtime;
        }
        if (thrown instanceof Error error) {
            throw error;
        }
        if (thrown != null) {
            throw new IllegalStateException(thrown);
        }
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }
}
