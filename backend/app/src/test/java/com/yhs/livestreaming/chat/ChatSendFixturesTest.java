package com.yhs.livestreaming.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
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
            CompletableFuture<Boolean> closed = CompletableFuture.supplyAsync(() -> stallInTheBody(server));

            assertThatThrownBy(() -> ChatSendFixtures.history(server.getLocalPort(), 1, "", null, Duration.ofSeconds(1)))
                    .isInstanceOf(TimeoutException.class);

            assertThat(closed.get(20, TimeUnit.SECONDS)).as("요청이 연결되고, 취소하면 그 연결이 닫힌다").isTrue();
        }
    }

    /** 본문의 앞부분만 보내고 멈춘다. 5초 안에 클라이언트가 연결을 닫으면 true, 연결이 오지 않거나 닫히지 않으면 false다. */
    private static boolean stallInTheBody(ServerSocket server) {
        try (Socket socket = server.accept()) {
            socket.setSoTimeout(5_000);
            InputStream in = socket.getInputStream();
            in.read(new byte[8_192]);
            socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 100\r\n\r\n{".getBytes(StandardCharsets.US_ASCII));
            return in.read() < 0;
        } catch (SocketTimeoutException stillOpen) {
            return false;
        } catch (IOException reset) {
            return true;
        }
    }
}
