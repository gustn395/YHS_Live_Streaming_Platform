package chatload;

import com.yhs.livestreaming.global.auth.AuthCookieNames;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;

/** 실행 한 번에 쓰는 서버·방송·회원·연결. 실행마다 DB·Redis를 비우고 서버를 새로 띄운다. */
final class LoadSession implements AutoCloseable {

    /** 연결 이만큼마다 다른 클라이언트 IP를 쓴다. IP별 동시 연결 상한(운영 기본값 100)의 절반이다. */
    private static final int CONNECTIONS_PER_IP = 50;
    private static final int EXISTING_MESSAGES = 100_000;
    private static final int HTTP_SECONDS = 30;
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

    LoadSession(LoadEnvironment environment, int cacheLimit, int members, Path serverLog) throws Exception {
        this.environment = environment;
        environment.reset();
        server = ServerProcess.start(environment, cacheLimit, "1g", serverLog);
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
     * 32개씩 열고, 하나라도 실패하면 이번에 연 연결을 모두 닫고 예외를 던진다.
     */
    void open(int count, StompConnection.Listener listener, Step afterConnect) throws Exception {
        ExecutorService opening = Executors.newFixedThreadPool(32, daemon("chatload-open"));
        List<Future<StompConnection>> opened = new ArrayList<>();
        List<StompConnection> ready = new ArrayList<>();
        try {
            int first = connections.size();
            for (int i = 0; i < count; i++) {
                int index = first + i;
                opened.add(opening.submit(() -> openOne(index, listener, afterConnect)));
            }
            for (Future<StompConnection> connection : opened) {
                ready.add(connection.get());
            }
            connections.addAll(ready);
        } catch (ExecutionException failed) {
            throw new IllegalStateException("연결 준비 실패: " + failed.getCause(), failed.getCause());
        } finally {
            opening.shutdownNow();
            if (ready.size() < count) {
                closeOpened(opening, opened);
            }
        }
    }

    private static void closeOpened(ExecutorService opening, List<Future<StompConnection>> opened)
            throws InterruptedException {
        opening.awaitTermination(HTTP_SECONDS, TimeUnit.SECONDS); // 여는 중이던 작업은 인터럽트로 끝나고 스스로 닫는다
        for (Future<StompConnection> connection : opened) {
            if (connection.isDone()) {
                try {
                    connection.get().close();
                } catch (ExecutionException closedByItself) {
                    // 준비에 실패한 연결은 여는 작업이 이미 닫았다
                }
            }
        }
    }

    private StompConnection openOne(int index, StompConnection.Listener listener, Step afterConnect) throws Exception {
        String cookie = index < tokens.size() ? AuthCookieNames.ACCESS_TOKEN + "=" + tokens.get(index) : null;
        StompConnection connection = StompConnection.open(clients.get(index % clients.size()), server.port(), index,
                csrf, cookie, "198.18.0." + (index / CONNECTIONS_PER_IP + 1), listener);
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
