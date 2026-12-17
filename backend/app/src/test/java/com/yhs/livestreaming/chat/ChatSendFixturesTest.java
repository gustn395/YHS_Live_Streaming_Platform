package com.yhs.livestreaming.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;

class ChatSendFixturesTest {

    @Test
    void historyThatStallsInTheBodyFailsWithinTheLimitAndIsCancelled() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("localhost"))) {
            server.setSoTimeout(5_000);
            Duration limit = Duration.ofSeconds(3);
            long deadline = System.nanoTime() + limit.toNanos(); // 시간 초과는 이보다 먼저 나지 않는다
            CompletableFuture<Boolean> closed = CompletableFuture.supplyAsync(() -> stallInTheBody(server, deadline));

            assertThatThrownBy(() -> ChatSendFixtures.history(server.getLocalPort(), 1, "", null, limit))
                    .isInstanceOf(TimeoutException.class);

            assertThat(closed.get(20, TimeUnit.SECONDS)).as("본문 일부를 보낸 뒤 취소하면 그 연결이 닫힌다").isTrue();
        }
    }

    /**
     * 본문의 앞부분만 보내고 멈춘다. 그 뒤 5초 안에 클라이언트가 연결을 닫으면 true, 닫지 않으면 false다. {@code deadline} 전에 보내지 못하면
     * 취소가 먼저였을 수 있으므로 예외다.
     */
    private static boolean stallInTheBody(ServerSocket server, long deadline) {
        try (Socket socket = server.accept()) {
            socket.setSoTimeout(5_000);
            InputStream in = socket.getInputStream();
            readHeaders(in);
            socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 100\r\n\r\n{".getBytes(StandardCharsets.US_ASCII));
            if (System.nanoTime() - deadline >= 0) {
                throw new IOException("보내기를 마쳤을 때 제한 시간이 지났다");
            }
            return closedByClient(in);
        } catch (IOException failed) {
            throw new UncheckedIOException("제한 시간 안에 본문 일부를 보내지 못했다", failed);
        }
    }

    private static void readHeaders(InputStream in) throws IOException {
        StringBuilder headers = new StringBuilder();
        while (headers.indexOf("\r\n\r\n") < 0) {
            int next = in.read();
            if (next < 0) {
                throw new IOException("요청 헤더가 끝나기 전에 연결이 닫혔다");
            }
            headers.append((char) next);
        }
    }

    private static boolean closedByClient(InputStream in) {
        try {
            return in.read() < 0;
        } catch (SocketTimeoutException stillOpen) {
            return false;
        } catch (IOException reset) {
            return true;
        }
    }
}
