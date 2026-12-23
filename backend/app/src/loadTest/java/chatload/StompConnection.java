package chatload;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongConsumer;

/**
 * 부하용 STOMP 연결 하나. 받은 프레임을 저장하지 않고 {@link Listener}에 바로 넘긴다. 프레임은 호출 동안만 유효한 글자열이고, 수신 시각은 마지막
 * 조각이 온 때의 {@link System#nanoTime()}이다. 화면처럼 10초 간격 heartbeat를 협상하며 보내는 일은 호출자가 한다.
 */
final class StompConnection implements WebSocket.Listener {

    interface Listener {

        /** MESSAGE 프레임. */
        void message(StompConnection connection, CharSequence frame, long nanos);

        /** 요청하지 않은 ERROR 프레임, 전송 실패, 연결 종료. 같은 연결에서 여러 번 올 수 있다. */
        void failure(StompConnection connection, boolean disconnected, String detail);
    }

    /** 서버가 끊은 연결을 도구의 연결과 맞춰 보려고 싣는 연결 번호. */
    static final String INDEX_HEADER = "X-Load-Connection";
    private static final Duration WAIT = Duration.ofSeconds(15);

    final int index;
    private final Listener listener;
    private final StringBuilder partial = new StringBuilder();
    /**
     * 수신과 종료 알림을 시각 기록부터 {@link Listener} 처리까지 묶는 잠금. 잡은 채로 네트워크나 Future의 완료를 기다리지 않는다.
     */
    private final Object receiving = new Object();
    private final CompletableFuture<Void> connected = new CompletableFuture<>();
    private volatile CompletableFuture<Void> receipt = new CompletableFuture<>();
    private volatile boolean closing;
    private final AtomicBoolean lost = new AtomicBoolean();
    WebSocket socket;
    /** JDK WebSocket은 앞 전송이 끝나기 전에 다시 보낼 수 없어 이어 붙인다. */
    private CompletableFuture<?> lastSend = CompletableFuture.completedFuture(null);

    StompConnection(int index, Listener listener) {
        this.index = index;
        this.listener = listener;
    }

    /** 연결하고 CONNECTED를 받을 때까지 기다린다. {@code accessCookie}가 null이면 비로그인이다. */
    static StompConnection open(HttpClient http, int port, int index, String csrf, String accessCookie,
                                String clientIp, Listener listener) throws Exception {
        return open(http, port, index, csrf, accessCookie, clientIp, listener, WAIT.toMillis(), () -> { });
    }

    /** WebSocket 연결부터 CONNECTED까지 합쳐 {@code limitMillis}를 넘기지 않는다. WebSocket이 열리면 {@code upgraded}를 부른다. */
    static StompConnection open(HttpClient http, int port, int index, String csrf, String accessCookie, String clientIp,
                                Listener listener, long limitMillis, Runnable upgraded) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(limitMillis);
        StompConnection connection = new StompConnection(index, listener);
        CompletableFuture<WebSocket> handshake = http.newWebSocketBuilder().connectTimeout(Duration.ofMillis(limitMillis))
                .header("Origin", LoadEnvironment.ORIGIN)
                .header("Cookie", "XSRF-TOKEN=" + csrf + (accessCookie == null ? "" : "; " + accessCookie))
                .header("X-Forwarded-For", clientIp)
                .header(INDEX_HEADER, String.valueOf(index))
                .buildAsync(URI.create("ws://127.0.0.1:" + port + "/ws/chat"), connection);
        try {
            connection.socket = handshake.get(limitMillis, TimeUnit.MILLISECONDS);
            upgraded.run();
            connection.send("CONNECT\naccept-version:1.2\nhost:localhost\nheart-beat:10000,10000\nX-XSRF-TOKEN:" + csrf
                    + "\n\n\0");
            connection.connected.get(Math.max(1, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
            return connection;
        } catch (Exception failed) { // 호출자는 이 연결을 받지 못하므로 여기서 닫는다. 업그레이드가 뒤늦게 끝나도 닫는다
            connection.closing = true;
            handshake.thenAccept(WebSocket::abort);
            throw failed;
        }
    }

    /** 구독하고 등록 확인(RECEIPT, CH-D041)을 기다린다. */
    void subscribeConfirmed(String id, String destination) throws Exception {
        subscribeAsync(id, destination, nanos -> { }).get(WAIT.toSeconds(), TimeUnit.SECONDS);
    }

    /**
     * 구독을 보내고 바로 돌아온다. RECEIPT가 오면 끝나고, 연결이 끊기면 예외로 끝난다. SUBSCRIBE를 보낸 것만으로는 끝나지 않는다.
     * {@code started}에는 프레임을 실제로 보내기 시작한 시각을 준다.
     */
    CompletableFuture<Void> subscribeAsync(String id, String destination, LongConsumer started) {
        CompletableFuture<Void> confirmed = new CompletableFuture<>();
        synchronized (receiving) {
            receipt = confirmed;
            if (lost.get()) { // 종료 알림은 이미 지나갔다
                confirmed.completeExceptionally(new IllegalStateException("이미 끊긴 연결이다"));
            }
        }
        send("SUBSCRIBE\nid:" + id + "\ndestination:" + destination + "\nreceipt:" + id + "\n\n\0", started);
        return confirmed;
    }

    void subscribe(String id, String destination) {
        send("SUBSCRIBE\nid:" + id + "\ndestination:" + destination + "\n\n\0");
    }

    void unsubscribe(String id) {
        send("UNSUBSCRIBE\nid:" + id + "\n\n\0");
    }

    /** 전송한다. {@code started}에는 앞 전송이 끝나 이 프레임을 실제로 보내기 시작한 시각({@link System#nanoTime()})을 준다. */
    void chat(long broadcastId, String body, LongConsumer started) {
        send("SEND\ndestination:/app/chat/" + broadcastId + "/send\ncontent-type:application/json\n\n" + body + "\0",
                started);
    }

    void heartbeat() {
        if (isOpen()) {
            send("\n");
        }
    }

    boolean isOpen() {
        return !closing && !lost.get();
    }

    /** 측정이 끝나 끊는다. 이 뒤의 종료는 실패로 알리지 않는다. */
    void close() {
        closing = true;
        socket.abort();
    }

    /** 처리 중인 수신·종료 알림이 끝나면 돌아온다. 그 뒤에 처리하는 것의 시각은 이 호출보다 늦다. */
    void finishReceiving() {
        synchronized (receiving) {
            // 잠금을 얻은 것으로 충분하다
        }
    }

    private void send(String frame) {
        send(frame, nanos -> { });
    }

    private synchronized void send(String frame, LongConsumer started) {
        lastSend = lastSend.thenCompose(previous -> {
            started.accept(System.nanoTime());
            return socket.sendText(frame, true);
        }).whenComplete((sent, failure) -> {
            if (failure != null) {
                lost("send: " + failure.getClass().getSimpleName());
            }
        });
    }

    private void lost(String detail) {
        synchronized (receiving) {
            if (closing || !lost.compareAndSet(false, true)) { // 종료 콜백이 겹쳐도 한 번만 알린다
                return;
            }
            IllegalStateException cause = new IllegalStateException(detail);
            connected.completeExceptionally(cause);
            receipt.completeExceptionally(cause);
            listener.failure(this, true, detail);
        }
    }

    @Override
    public void onOpen(WebSocket webSocket) {
        webSocket.request(1);
    }

    @Override
    public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
        synchronized (receiving) {
            if (!last) {
                partial.append(data);
            } else if (partial.length() == 0) {
                frame(data, System.nanoTime());
            } else {
                partial.append(data);
                frame(partial, System.nanoTime());
                partial.setLength(0);
            }
        }
        webSocket.request(1);
        return null;
    }

    private void frame(CharSequence frame, long nanos) {
        switch (frame.charAt(0)) {
            case 'M' -> listener.message(this, frame, nanos);
            case 'R' -> receipt.complete(null);
            case 'C' -> connected.complete(null);
            case '\n' -> {
                // 서버 heartbeat
            }
            default -> listener.failure(this, false, frame.toString().lines().limit(2).toList().toString());
        }
    }

    @Override
    public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
        lost("close " + statusCode);
        return null;
    }

    @Override
    public void onError(WebSocket webSocket, Throwable error) {
        lost("error: " + error.getClass().getSimpleName());
    }
}
