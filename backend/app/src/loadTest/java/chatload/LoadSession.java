package chatload;

import com.yhs.livestreaming.global.auth.AuthCookieNames;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 실행 한 번에 쓰는 서버·방송·회원·연결. 실행마다 DB·Redis를 비우고 서버를 새로 띄운다. */
final class LoadSession implements AutoCloseable {

    /** 연결 이만큼마다 다른 클라이언트 IP를 쓴다. IP별 동시 연결 상한(운영 기본값 100)의 절반이다. */
    private static final int CONNECTIONS_PER_IP = 50;
    private static final int EXISTING_MESSAGES = 100_000;
    private static final int HTTP_SECONDS = 30;
    private static final Pattern EXPIRY = Pattern.compile("\"exp\":(\\d+)");
    private static final String CSRF_COOKIE = "XSRF-TOKEN=";

    final ServerProcess server;
    final long owner;
    final List<StompConnection> connections = new ArrayList<>();
    private final List<String> tokens = new ArrayList<>();
    private final LoadEnvironment environment;
    private final ExecutorService receiving = Executors.newFixedThreadPool(6, daemon("chatload-receive"));
    private final ScheduledExecutorService heartbeats =
            Executors.newSingleThreadScheduledExecutor(daemon("chatload-heartbeat"));
    private final List<HttpClient> clients = new ArrayList<>();
    private final String csrf;

    LoadSession(LoadEnvironment environment, int cacheLimit, int members, Path serverLog, String... serverOptions)
            throws Exception {
        this.environment = environment;
        environment.reset();
        server = ServerProcess.start(environment, cacheLimit, "1g", serverLog, serverOptions);
        try {
            if (server.cacheLimit() != cacheLimit) {
                throw new IllegalStateException("조회 캐시 한도가 적용되지 않았다: " + server.cacheLimit());
            }
            owner = environment.member("loadowner");
            for (int i = 0; i < members; i++) {
                tokens.add(server.token(environment.member("load" + i)));
            }
            for (int i = 0; i < 4; i++) { // 클라이언트마다 선택기 스레드가 하나라 수신을 나눈다
                clients.add(HttpClient.newBuilder().executor(receiving).build());
            }
            csrf = issueCsrf();
        } catch (Exception failed) {
            receiving.shutdownNow();
            server.kill();
            throw failed;
        }
    }

    /** 발급받은 Access Token 중 가장 이른 만료 시각({@code exp}). */
    Instant tokensExpireAt() {
        return tokens.stream().map(LoadSession::expiresAt).min(Instant::compareTo).orElse(Instant.MAX);
    }

    private static Instant expiresAt(String token) {
        Matcher exp = EXPIRY.matcher(new String(Base64.getUrlDecoder().decode(token.split("\\.")[1]),
                StandardCharsets.UTF_8));
        if (!exp.find()) {
            throw new IllegalStateException("Access Token에 만료 시각이 없다");
        }
        return Instant.ofEpochSecond(Long.parseLong(exp.group(1)));
    }

    /** 앞으로 {@code seconds}초 동안 보낼 수 없으면 시작하지 않는다. 토큰을 갱신하지 않으므로 도중에 만료되면 전송이 거부된다. */
    static void requireTokens(Instant expireAt, Instant now, long seconds) {
        if (now.plusSeconds(seconds).isAfter(expireAt)) {
            throw new IllegalStateException("Access Token이 측정 중에 만료된다: 필요 " + seconds + "초, 남은 시간 "
                    + Duration.between(now, expireAt).toSeconds() + "초");
        }
    }

    /** 기록이 쌓인 LIVE 방송. */
    long broadcast() {
        long id = environment.liveBroadcast(owner);
        environment.existingMessages(id, owner, EXISTING_MESSAGES);
        return id;
    }

    interface Step {

        void accept(StompConnection connection) throws Exception;
    }

    /**
     * 연결을 {@code count}개 열어 {@link #connections}에 더한다. 처음 회원 수만큼은 로그인 연결이고 나머지는 비로그인이다. 한 번에 최대
     * 32개씩 열고, 하나라도 실패하면 이번에 연 연결을 모두 닫고 예외를 던진다. 그때까지 준비를 마치지 못한 연결은 준비가 끝나는 대로 닫힌다.
     */
    void open(int count, StompConnection.Listener listener, Step afterConnect) throws Exception {
        ExecutorService opening = Executors.newFixedThreadPool(32, daemon("chatload-open"));
        List<CompletableFuture<StompConnection>> opened = new ArrayList<>();
        List<StompConnection> ready = new ArrayList<>();
        try {
            int first = connections.size();
            for (int i = 0; i < count; i++) {
                int index = first + i;
                CompletableFuture<StompConnection> connection = new CompletableFuture<>();
                opened.add(connection);
                opening.execute(() -> {
                    try {
                        connection.complete(openOne(index, listener, afterConnect));
                    } catch (Throwable failed) { // 여기서 전하지 않으면 기다리는 쪽이 끝나지 않는다
                        connection.completeExceptionally(failed);
                    }
                });
            }
            for (CompletableFuture<StompConnection> connection : opened) {
                ready.add(connection.get());
            }
            connections.addAll(ready);
        } catch (ExecutionException failed) {
            throw new IllegalStateException("연결 준비 실패: " + failed.getCause(), failed.getCause());
        } finally {
            opening.shutdownNow();
            if (ready.size() < count) {
                opened.forEach(connection -> connection.thenAccept(StompConnection::close));
            }
        }
    }

    /** 끊긴 연결을 같은 번호로 다시 연다. */
    void reopen(int index, StompConnection.Listener listener, Step afterConnect) throws Exception {
        connections.set(index, openOne(index, listener, afterConnect));
    }

    private StompConnection openOne(int index, StompConnection.Listener listener, Step afterConnect) throws Exception {
        return openAs(index < tokens.size() ? index : -1, index, listener, afterConnect);
    }

    /** 회원 {@code member}(음수면 비로그인)로 연결을 연다. {@link #connections}에는 넣지 않으므로 호출자가 넣거나 닫는다. */
    StompConnection openAs(int member, int index, StompConnection.Listener listener, Step afterConnect)
            throws Exception {
        String cookie = member < 0 ? null : cookie(member);
        StompConnection connection = StompConnection.open(clients.get(index % clients.size()), server.port(), index,
                csrf, cookie, clientIp(index), listener);
        try { // 닫힌 연결은 heartbeat를 보내지 않고, 예약은 이 실행이 끝날 때 함께 없어진다
            heartbeats.scheduleAtFixedRate(connection::heartbeat, 5_000 + index * 37L % 5_000, 10_000,
                    TimeUnit.MILLISECONDS);
            afterConnect.accept(connection);
            return connection;
        } catch (Exception failed) {
            connection.close();
            throw failed;
        }
    }

    /** 화면의 연결 시도 하나. 준비 단계가 실패해도 다시 하지 않는다. {@link #connections}에는 넣지 않는다. */
    StompConnection dial(int member, int index, StompConnection.Listener listener, long limitMillis, Runnable upgraded)
            throws Exception {
        StompConnection connection = StompConnection.open(clients.get(index % clients.size()), server.port(), index, csrf,
                member < 0 ? null : cookie(member), clientIp(index), listener, limitMillis, upgraded);
        heartbeats.scheduleAtFixedRate(connection::heartbeat, 5_000 + index * 37L % 5_000, 10_000, TimeUnit.MILLISECONDS);
        return connection;
    }

    private String cookie(int member) {
        return AuthCookieNames.ACCESS_TOKEN + "=" + tokens.get(member);
    }

    private static String clientIp(int index) {
        return "198.18.0." + (index / CONNECTIONS_PER_IP + 1);
    }

    /** 회원으로 부르는 GET. */
    String get(String path, int member) throws Exception {
        HttpResponse<String> response = clients.get(member % clients.size()).sendAsync(HttpRequest.newBuilder(
                URI.create("http://127.0.0.1:" + server.port() + path)).header("Cookie", cookie(member)).build(),
                HttpResponse.BodyHandlers.ofString()).get(HTTP_SECONDS, TimeUnit.SECONDS);
        if (response.statusCode() != 200) {
            throw new IllegalStateException(path + " 응답 " + response.statusCode());
        }
        return response.body();
    }

    /** 본문까지 {@code limitNanos} 안에 받지 못하면 요청을 취소하고 TimeoutException을 던진다. */
    String getWithin(String path, long limitNanos) throws Exception {
        CompletableFuture<HttpResponse<String>> request = clients.get(0).sendAsync(HttpRequest.newBuilder(
                URI.create("http://127.0.0.1:" + server.port() + path)).build(), HttpResponse.BodyHandlers.ofString());
        try {
            HttpResponse<String> response = request.get(limitNanos, TimeUnit.NANOSECONDS);
            if (response.statusCode() != 200) {
                throw new IllegalStateException(path + " 응답 " + response.statusCode());
            }
            return response.body();
        } finally {
            request.cancel(true); // 이미 끝났으면 아무 일도 하지 않는다
        }
    }

    String get(String path) throws Exception {
        HttpResponse<String> response = request(path, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new IllegalStateException(path + " 응답 " + response.statusCode());
        }
        return response.body();
    }

    /** 본문까지 {@link #HTTP_SECONDS}초 안에 받지 못하면 예외다. */
    private <T> HttpResponse<T> request(String path, HttpResponse.BodyHandler<T> body) throws Exception {
        return clients.get(0).sendAsync(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + path))
                .build(), body).get(HTTP_SECONDS, TimeUnit.SECONDS);
    }

    private String issueCsrf() throws Exception {
        HttpResponse<Void> response = request("/api/v1/auth/csrf", HttpResponse.BodyHandlers.discarding());
        return response.headers().allValues("Set-Cookie").stream().filter(cookie -> cookie.startsWith(CSRF_COOKIE))
                .map(cookie -> cookie.substring(CSRF_COOKIE.length(), cookie.indexOf(';'))).findFirst()
                .orElseThrow(() -> new IllegalStateException("CSRF 쿠키를 받지 못했다"));
    }

    private static ThreadFactory daemon(String name) {
        return task -> {
            Thread thread = new Thread(task, name);
            thread.setDaemon(true);
            return thread;
        };
    }

    @Override
    public void close() {
        heartbeats.shutdownNow();
        connections.forEach(StompConnection::close);
        server.close();
        receiving.shutdownNow();
    }
}
