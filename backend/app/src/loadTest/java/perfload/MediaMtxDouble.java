package perfload;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.yhs.livestreaming.streaming.app.MediaKickResult;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;

/**
 * RF-F48 측정용 MediaMTX Control API 대역(RF-D026 (4)). 측정 도구 프로세스 안에서 127.0.0.1에만 열고 kick 요청만 받는다. 응답은 측정
 * 도구가 연결 식별자·호출 순번마다 정한다. 대역 수치는 실제 MediaMTX 수치가 아니다(RF-D026 (6)).
 *
 * <p>응답과 실제 {@code MediaMtxSessionClient} 분류의 대응은 {@link Reply#expected()}이고 {@code MediaMtxDoubleTest}가 실제 Client로
 * 확인한다. 인증 헤더는 값을 남기지 않고 있는지만 남긴다.
 */
final class MediaMtxDouble implements AutoCloseable {

    /** 측정 서버에 넘기는 고정 루프백 포트(RF-D025 (1): 비교 설정은 고정 상수로만 넘긴다). 쓰는 중이면 측정을 시작하지 않는다. */
    static final int PORT = 19_997;
    static final String BASE_URL = "http://127.0.0.1:" + PORT;
    private static final String KICK_PREFIX = "/v3/webrtc/sessions/kick/";

    /** 대역 응답. 실제 MediaMTX v1.21.4 응답 형식(JSON 오류 본문)을 흉내 낸다. */
    enum Reply {
        /** 200: 끊었다. */
        OK(MediaKickResult.STOPPED),
        /** 세션 없음 JSON 404: 이미 끊겼다. */
        NOT_FOUND(MediaKickResult.STOPPED),
        /** 400 JSON: 다시 해도 안 되는 실패. */
        BAD_REQUEST(MediaKickResult.FAILED),
        /** 503: 다시 할 수 있는 실패. */
        UNAVAILABLE(MediaKickResult.RETRYABLE),
        /** 지연 뒤 200. 지연은 Client 읽기 제한 시간보다 짧게 둔다. */
        DELAY(MediaKickResult.STOPPED),
        /** Client 읽기 제한 시간보다 오래 잡고 있다가 200. Client는 시간 초과로 본다. */
        TIMEOUT(MediaKickResult.RETRYABLE);

        private final MediaKickResult expected;

        Reply(MediaKickResult expected) {
            this.expected = expected;
        }

        /** 실제 Client가 이 응답을 분류해야 하는 결과(ST-D038). */
        MediaKickResult expected() {
            return expected;
        }
    }

    /**
     * kick 호출 한 번. {@code attempt}는 같은 연결 식별자에 대한 1부터의 순번이다. 받은 때 남긴다: 시간 초과 응답은 Client가 끊은 뒤에도
     * 잡고 있으므로 응답을 마친 때 남기면 종료 응답 직후의 호출 수 확인에서 빠진다.
     */
    record Call(String connectionId, int attempt, Reply reply, boolean authorized, long startNanos) {
    }

    private final HttpServer server;
    private final ExecutorService workers = Executors.newFixedThreadPool(8);
    private final Duration delay;
    private final Duration hold;
    private final Map<String, AtomicInteger> attempts = new ConcurrentHashMap<>();
    private final List<Call> calls = new ArrayList<>();
    private volatile BiFunction<String, Integer, Reply> replies = (id, attempt) -> Reply.OK;
    private volatile int delaySamples;
    private volatile Runnable sampler = () -> { };

    /**
     * @param port  0이면 빈 포트(테스트용). 측정은 {@link #PORT}.
     * @param delay {@link Reply#DELAY} 지연
     * @param hold  {@link Reply#TIMEOUT}에서 응답을 잡고 있는 시간
     */
    MediaMtxDouble(int port, Duration delay, Duration hold) throws IOException {
        this.delay = delay;
        this.hold = hold;
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0);
        server.createContext(KICK_PREFIX, this::handle);
        server.setExecutor(workers);
        server.start();
    }

    int port() {
        return server.getAddress().getPort();
    }

    /** 연결 식별자·호출 순번마다 응답을 정한다. 순번은 {@link #clearCalls()}로 다시 1부터 센다. */
    void reply(BiFunction<String, Integer, Reply> replies) {
        this.replies = replies;
    }

    /** {@link Reply#DELAY} 응답 동안 {@code count}번 고르게 나눠 {@code sampler}를 부른다(점유 확인). 0이면 부르지 않는다. */
    void sampleDuringDelay(int count, Runnable sampler) {
        this.sampler = sampler;
        this.delaySamples = count;
    }

    synchronized List<Call> calls() {
        return List.copyOf(calls);
    }

    synchronized void clearCalls() {
        calls.clear();
        attempts.clear();
    }

    private void handle(HttpExchange exchange) throws IOException {
        long start = System.nanoTime();
        try (exchange) {
            String path = exchange.getRequestURI().getPath();
            if (!"POST".equals(exchange.getRequestMethod()) || !path.startsWith(KICK_PREFIX)) {
                send(exchange, 404, "text/plain", "404 page not found");
                return;
            }
            String id = path.substring(KICK_PREFIX.length());
            int attempt = attempts.computeIfAbsent(id, key -> new AtomicInteger()).incrementAndGet();
            Reply reply = replies.apply(id, attempt);
            String authorization = exchange.getRequestHeaders().getFirst("Authorization");
            boolean authorized = authorization != null && authorization.regionMatches(true, 0, "Basic ", 0, 6);
            synchronized (this) {
                calls.add(new Call(id, attempt, reply, authorized, start));
            }
            respond(exchange, reply);
        }
    }

    private void respond(HttpExchange exchange, Reply reply) throws IOException {
        switch (reply) {
            case OK -> send(exchange, 200, null, "");
            case NOT_FOUND -> send(exchange, 404, "application/json", "{\"error\":\"session not found\"}");
            case BAD_REQUEST -> send(exchange, 400, "application/json", "{\"error\":\"invalid request\"}");
            case UNAVAILABLE -> send(exchange, 503, "application/json", "{\"error\":\"unavailable\"}");
            case DELAY -> {
                waitWithSamples(delay);
                send(exchange, 200, null, "");
            }
            case TIMEOUT -> {
                pause(hold);
                send(exchange, 200, null, ""); // Client는 이미 끊었다. 쓰기 실패는 무시한다
            }
        }
    }

    private void waitWithSamples(Duration total) {
        int count = delaySamples;
        if (count <= 0) {
            pause(total);
            return;
        }
        Duration slice = total.dividedBy(count + 1L);
        for (int i = 0; i < count; i++) {
            pause(slice);
            sampler.run();
        }
        pause(slice);
    }

    private static void pause(Duration duration) {
        try {
            Thread.sleep(duration.toMillis());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private static void send(HttpExchange exchange, int status, String contentType, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        if (contentType != null) {
            exchange.getResponseHeaders().set("Content-Type", contentType);
        }
        try {
            exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
            if (bytes.length > 0) {
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(bytes);
                }
            }
        } catch (IOException clientGone) {
            // 시간 초과로 Client가 먼저 끊은 연결
        }
    }

    @Override
    public void close() {
        server.stop(0);
        workers.shutdownNow();
        try {
            workers.awaitTermination(10, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }
}
