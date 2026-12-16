package testsupport;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * 실제 포트 STOMP 통합 테스트용 클라이언트(CH-D019 (2)). JDK WebSocket으로 STOMP 프레임 문자열을 그대로 보내므로 CONNECT 전 프레임,
 * Destination 없는 프레임, ACK처럼 일반 STOMP 클라이언트가 막는 프레임도 보낼 수 있고, 서버가 닫은 종료 코드를 받는다.
 */
public final class RawStompClient implements WebSocket.Listener {

    private static final Duration WAIT = Duration.ofSeconds(10);

    private final BlockingQueue<Frame> frames = new LinkedBlockingQueue<>();
    private final CompletableFuture<Integer> closed = new CompletableFuture<>();
    private final StringBuilder partial = new StringBuilder();
    private WebSocket socket;

    private RawStompClient() {
    }

    /** STOMP 프레임 하나. */
    public record Frame(String command, Map<String, String> headers, String body) {

        public String header(String name) {
            return headers.get(name);
        }
    }

    /** 핸드셰이크 거부를 나타낸다. */
    public static final class HandshakeRejected extends RuntimeException {

        private final int status;

        HandshakeRejected(int status) {
            super("handshake status " + status);
            this.status = status;
        }

        public int status() {
            return status;
        }
    }

    /** 실제 발급 API({@code GET /api/v1/auth/csrf})로 CSRF 토큰(쿠키 원값)을 받는다. */
    public static String issueCsrf(int port) throws Exception {
        HttpResponse<Void> response = HttpClient.newHttpClient().send(HttpRequest.newBuilder(
                URI.create("http://localhost:" + port + "/api/v1/auth/csrf")).GET().build(),
                HttpResponse.BodyHandlers.discarding());
        return response.headers().allValues("Set-Cookie").stream()
                .filter(cookie -> cookie.startsWith("XSRF-TOKEN="))
                .map(cookie -> cookie.substring("XSRF-TOKEN=".length(), cookie.indexOf(';')))
                .findFirst().orElseThrow(() -> new AssertionError("CSRF 쿠키를 받지 못했다"));
    }

    /**
     * 핸드셰이크한다. {@code origin}이 null이면 Origin 헤더를 보내지 않고, {@code cookie}가 null이면 Cookie 헤더를 보내지 않는다.
     *
     * @throws HandshakeRejected 서버가 업그레이드를 거부했을 때(HTTP 상태 포함)
     */
    public static RawStompClient open(int port, String origin, String cookie) {
        return open(port, origin, cookie, Map.of());
    }

    /** 핸드셰이크 요청에 헤더를 더 싣는다(예: 신뢰 프록시가 붙이는 {@code X-Forwarded-For}). */
    public static RawStompClient open(int port, String origin, String cookie, Map<String, String> extraHeaders) {
        RawStompClient client = new RawStompClient();
        WebSocket.Builder builder = HttpClient.newHttpClient().newWebSocketBuilder().connectTimeout(WAIT);
        if (origin != null) {
            builder.header("Origin", origin);
        }
        if (cookie != null) {
            builder.header("Cookie", cookie);
        }
        extraHeaders.forEach(builder::header);
        try {
            client.socket = builder.buildAsync(URI.create("ws://localhost:" + port + "/ws/chat"), client)
                    .get(WAIT.toSeconds(), TimeUnit.SECONDS);
        } catch (java.util.concurrent.ExecutionException ex) {
            if (ex.getCause() instanceof WebSocketHandshakeException handshake) {
                HttpResponse<?> response = handshake.getResponse();
                throw new HandshakeRejected(response.statusCode());
            }
            throw new IllegalStateException(ex.getCause());
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
        return client;
    }

    /** 프레임을 보낸다. 헤더는 넣은 순서대로 쓴다. */
    public RawStompClient send(String command, Map<String, String> headers, String body) {
        StringBuilder frame = new StringBuilder(command).append('\n');
        headers.forEach((name, value) -> frame.append(name).append(':').append(value).append('\n'));
        frame.append('\n').append(body == null ? "" : body).append('\0');
        socket.sendText(frame, true).join();
        return this;
    }

    /** CONNECT(STOMP 1.2, heartbeat 없음). {@code csrfToken}이 null이면 CSRF 헤더를 보내지 않는다. */
    public RawStompClient connect(String csrfToken) {
        return connect(csrfToken, "0,0");
    }

    /** {@code heart-beat} 헤더 값을 정해 CONNECT한다. 이 클라이언트는 heartbeat를 실제로 보내지 않는다. */
    public RawStompClient connect(String csrfToken, String heartBeat) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("accept-version", "1.2");
        headers.put("host", "localhost");
        headers.put("heart-beat", heartBeat);
        if (csrfToken != null) {
            headers.put("X-XSRF-TOKEN", csrfToken);
        }
        return send("CONNECT", headers, null);
    }

    /** 클라이언트 heartbeat(빈 줄) 하나를 보낸다. */
    public RawStompClient sendHeartbeat() {
        socket.sendText("\n", true).join();
        return this;
    }

    public RawStompClient subscribe(String id, String destination) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("id", id);
        if (destination != null) {
            headers.put("destination", destination);
        }
        return send("SUBSCRIBE", headers, null);
    }

    /** {@code receipt} 헤더를 실은 SUBSCRIBE(CH-D041). 값은 그대로 쓰므로 STOMP 이스케이프는 호출자가 한다. */
    public RawStompClient subscribeWithReceipt(String id, String destination, String receipt) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("id", id);
        headers.put("destination", destination);
        headers.put("receipt", receipt);
        return send("SUBSCRIBE", headers, null);
    }

    public RawStompClient sendTo(String destination, String body) {
        Map<String, String> headers = new LinkedHashMap<>();
        if (destination != null) {
            headers.put("destination", destination);
        }
        headers.put("content-type", "application/json");
        return send("SEND", headers, body);
    }

    /** 다음 프레임. 시간 안에 없으면 실패한다. */
    public Frame next() {
        try {
            Frame frame = frames.poll(WAIT.toMillis(), TimeUnit.MILLISECONDS);
            if (frame == null) {
                throw new AssertionError("STOMP 프레임을 받지 못했다");
            }
            return frame;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }

    /** 지금까지 받은 프레임 중 하나를 기다리지 않고 꺼낸다. 없으면 null. */
    public Frame poll(Duration wait) {
        try {
            return frames.poll(wait.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }

    /** 서버가 연결을 닫을 때까지 기다리고 종료 코드를 돌려준다. */
    public int awaitClose() {
        try {
            return closed.get(WAIT.toSeconds(), TimeUnit.SECONDS);
        } catch (Exception ex) {
            throw new AssertionError("서버가 연결을 닫지 않았다", ex);
        }
    }

    public boolean isClosed() {
        return closed.isDone() || socket.isInputClosed();
    }

    public void abort() {
        if (socket != null) {
            socket.abort();
        }
    }

    @Override
    public void onOpen(WebSocket webSocket) {
        webSocket.request(1);
    }

    @Override
    public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
        partial.append(data);
        if (last) {
            parse(partial.toString());
            partial.setLength(0);
        }
        webSocket.request(1);
        return null;
    }

    @Override
    public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
        closed.complete(statusCode);
        return null;
    }

    @Override
    public void onError(WebSocket webSocket, Throwable error) {
        closed.completeExceptionally(error instanceof CompletionException ? error.getCause() : error);
    }

    private void parse(String text) {
        for (String raw : text.split("\0")) {
            String frame = raw.replaceFirst("^\\n+", "");
            if (frame.isEmpty()) {
                continue;
            }
            int bodyStart = frame.indexOf("\n\n");
            String head = bodyStart < 0 ? frame : frame.substring(0, bodyStart);
            String body = bodyStart < 0 ? "" : frame.substring(bodyStart + 2);
            String[] lines = head.split("\n");
            Map<String, String> headers = new LinkedHashMap<>();
            for (int i = 1; i < lines.length; i++) {
                int colon = lines[i].indexOf(':');
                if (colon > 0) {
                    headers.putIfAbsent(lines[i].substring(0, colon), lines[i].substring(colon + 1));
                }
            }
            frames.add(new Frame(lines[0], headers, body));
        }
    }
}
