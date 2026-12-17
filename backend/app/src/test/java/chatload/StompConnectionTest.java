package chatload;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.InputStream;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class StompConnectionTest {

    private final AtomicInteger disconnects = new AtomicInteger();
    private final StompConnection.Listener listener = new StompConnection.Listener() {
        @Override
        public void message(StompConnection connection, CharSequence frame, long nanos) {
        }

        @Override
        public void failure(StompConnection connection, boolean disconnected, String detail) {
            disconnects.incrementAndGet();
        }
    };

    @Test
    void sendStartsOnlyWhenTheEarlierSendOfTheConnectionIsDone() {
        List<CompletableFuture<WebSocket>> sends = new ArrayList<>();
        StompConnection connection = new StompConnection(0, listener);
        connection.socket = (WebSocket) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {WebSocket.class}, (proxy, method, arguments) -> {
                    sends.add(new CompletableFuture<>());
                    return sends.get(sends.size() - 1);
                });
        List<String> started = new ArrayList<>();

        connection.chat(1, "{}", nanos -> started.add("first"));
        connection.chat(1, "{}", nanos -> started.add("second"));
        assertThat(sends).hasSize(1);
        assertThat(started).containsExactly("first");

        sends.get(0).complete(null);
        assertThat(sends).hasSize(2);
        assertThat(started).containsExactly("first", "second");
    }

    @Test
    void receiptOfAConnectionThatIsAlreadyLostFailsAtOnce() {
        StompConnection connection = new StompConnection(0, listener);
        connection.socket = (WebSocket) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {WebSocket.class}, (proxy, method, arguments) -> CompletableFuture.completedFuture(null));
        connection.onClose(connection.socket, 1006, "");

        long start = System.nanoTime();
        assertThatThrownBy(() -> connection.subscribeConfirmed("t", "/topic/chat/1"))
                .isInstanceOf(ExecutionException.class);
        assertThat(System.nanoTime() - start).isLessThan(5_000_000_000L);
    }

    @Test
    void simultaneousCloseAndErrorAreOneDisconnect() throws Exception {
        int times = 20_000;
        StompConnection[] connections = new StompConnection[times];
        for (int i = 0; i < times; i++) {
            connections[i] = new StompConnection(i, listener);
        }
        CyclicBarrier together = new CyclicBarrier(2);
        Thread other = new Thread(() -> forEach(connections, together, c -> c.onError(null, new RuntimeException())));
        other.start();
        forEach(connections, together, c -> c.onClose(null, 1006, ""));
        other.join();

        assertThat(disconnects).hasValue(times);
    }

    private static void forEach(StompConnection[] connections, CyclicBarrier together,
                                java.util.function.Consumer<StompConnection> action) {
        try {
            for (int i = 0; i < connections.length; i++) {
                if (i % 100 == 0) {
                    together.await();
                }
                action.accept(connections[i]);
            }
        } catch (Exception failed) {
            throw new IllegalStateException(failed);
        }
    }

    /** 준비를 기다리다 실패하면 소켓이 닫혀야 한다. 업그레이드를 마친 뒤일 수도, 실패한 뒤에 업그레이드가 끝날 수도 있다. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void socketIsClosedWhenTheConnectionIsNotReady(boolean upgradedBeforeFailure) throws Exception {
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            CompletableFuture<Throwable> failure = new CompletableFuture<>();
            Thread opening = new Thread(() -> {
                try {
                    StompConnection.open(HttpClient.newHttpClient(), server.getLocalPort(), 0, "csrf", null, "198.18.0.1",
                            listener);
                    failure.complete(null);
                } catch (Throwable failed) {
                    failure.complete(failed);
                }
            });
            opening.start();
            try (Socket socket = server.accept()) {
                socket.setSoTimeout(5_000);
                InputStream in = socket.getInputStream();
                if (upgradedBeforeFailure) {
                    upgrade(socket, in);
                    assertThat(in.read()).isPositive(); // CONNECT 프레임이 왔다
                }
                opening.interrupt();
                assertThat(failure.get()).isInstanceOf(InterruptedException.class);
                if (!upgradedBeforeFailure) {
                    upgrade(socket, in);
                }
                assertThat(readUntilClosed(in)).isTrue();
            }
        }
    }

    private static void upgrade(Socket socket, InputStream in) throws Exception {
        StringBuilder request = new StringBuilder();
        while (request.indexOf("\r\n\r\n") < 0) {
            request.append((char) in.read());
        }
        String key = request.toString().lines().filter(line -> line.toLowerCase().startsWith("sec-websocket-key:"))
                .findFirst().orElseThrow().split(":", 2)[1].trim();
        String accept = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1")
                .digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes(StandardCharsets.US_ASCII)));
        socket.getOutputStream().write(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                + "Sec-WebSocket-Accept: " + accept + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
    }

    private static boolean readUntilClosed(InputStream in) {
        try {
            while (in.read() >= 0) {
                // 이미 보낸 CONNECT의 나머지
            }
            return true;
        } catch (java.net.SocketTimeoutException stillOpen) {
            return false;
        } catch (java.io.IOException reset) {
            return true;
        }
    }
}
