package com.yhs.livestreaming.chat.in.websocket;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.tomcat.autoconfigure.servlet.TomcatServletWebServerAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.DispatcherServletAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.handler.TextWebSocketHandler;

/**
 * CH-T054 (2)~(4): 받지 않는 클라이언트 때문에 실제 Tomcat의 쓰기가 막힌 연결을 마감에 닫는다. 마감부터 정리 통지까지 걸리는 시간과, 종료
 * 실행기가 막혔을 때 Tomcat의 전송 제한(20초)으로 끝나는 것을 확인한다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        classes = ErrorThenCloseServerTest.ServerConfig.class)
class ErrorThenCloseServerTest {

    private static final int LIMIT_MS = 1_000;
    private static final TextMessage ERROR = new TextMessage("ERROR\nmessage:x\n\n\0");

    @LocalServerPort
    private int port;

    @Autowired
    private Connections connections;

    @Autowired
    private ChatSessionCloser closer;

    @Autowired
    private ThreadPoolTaskScheduler scheduler;

    private final CountDownLatch busy = new CountDownLatch(1);
    private final List<Socket> sockets = new ArrayList<>();

    @AfterEach
    void cleanUp() throws IOException {
        busy.countDown();
        for (Socket socket : sockets) {
            socket.close();
        }
    }

    @Test
    void blockedConnectionIsClosedSoonAfterTheDeadline() throws Exception {
        Blocked connection = blockedConnection(LIMIT_MS);
        connection.reject();
        assertThat(scheduler.getScheduledThreadPoolExecutor().getQueue()).as("마감을 기다린다").hasSize(1);

        Closed closed = connections.closed.poll(10, TimeUnit.SECONDS);

        assertThat(closed).as("정리 통지").isNotNull();
        assertThat(closed.code()).isEqualTo(CloseStatus.SESSION_NOT_RELIABLE.getCode());
        long delay = TimeUnit.NANOSECONDS.toMillis(closed.at() - connection.deadline());
        System.out.println("마감부터 정리 통지까지(ms, 1건): " + delay);
        assertThat(delay).isBetween(-20L, 2_000L);
        assertThat(connections.closed.poll(300, TimeUnit.MILLISECONDS)).as("중복 통지").isNull();
    }

    @Test
    void connectionsExpiringTogetherShareTheCloserThreads() throws Exception {
        List<Blocked> blocked = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            blocked.add(blockedConnection(60_000)); // 준비하는 동안 마감이 지나지 않게 한다
        }
        long expired = System.nanoTime();
        for (Blocked connection : blocked) {
            closer.reserve(Duration.ZERO, () -> {
                try {
                    connection.decorated.close(CloseStatus.SESSION_NOT_RELIABLE);
                } catch (IOException failure) {
                    throw new IllegalStateException(failure);
                }
            });
        }

        List<Long> delays = new ArrayList<>();
        for (int i = 0; i < blocked.size(); i++) {
            Closed closed = connections.closed.poll(10, TimeUnit.SECONDS);
            assertThat(closed).as("정리 통지").isNotNull();
            assertThat(closed.code()).isEqualTo(CloseStatus.SESSION_NOT_RELIABLE.getCode());
            delays.add(TimeUnit.NANOSECONDS.toMillis(closed.at() - expired));
        }
        System.out.println("동시 만료부터 정리 통지까지(ms, 스레드 4개·40건): " + delays);
        assertThat(delays).allMatch(ms -> ms < 5_000);
        assertThat(closer.waiting()).isZero();
    }

    @Test
    void blockedConnectionStillEndsWhenTheCloserIsStuck() throws Exception {
        occupyCloserThreads();
        Blocked connection = blockedConnection(LIMIT_MS);
        connection.reject();

        Closed closed = connections.closed.poll(30, TimeUnit.SECONDS);

        assertThat(closed).as("정리 통지").isNotNull();
        System.out.println("종료 실행기가 막혔을 때 마감부터 정리 통지까지(ms): "
                + TimeUnit.NANOSECONDS.toMillis(closed.at() - connection.deadline()) + ", code=" + closed.code());
        assertThat(closer.waiting()).isZero();
        assertThat(scheduler.getScheduledThreadPoolExecutor().getQueue()).isEmpty();
    }

    @Test
    void blockedConnectionStillEndsAfterTheCloserGaveUp() throws Exception {
        ChatSessionCloser full = new ChatSessionCloser(scheduler, new ChatLimitWarnings(Clock.systemUTC()), 1, 1,
                Duration.ofMillis(10));
        try {
            CountDownLatch started = new CountDownLatch(1);
            full.reserve(Duration.ZERO, () -> {
                started.countDown();
                awaitBusy();
            });
            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
            full.reserve(Duration.ZERO, () -> { }); // 대기열을 채운다
            Blocked connection = blockedConnection(LIMIT_MS, full);
            connection.reject();
            Thread.sleep(8_000); // 재시도 100번은 마감 뒤 몇 초면 끝난다
            assertThat(scheduler.getScheduledThreadPoolExecutor().getQueue()).as("재시도 소진").isEmpty();
            assertThat(connections.closed).as("아직 Tomcat의 쓰기가 막혀 있다").isEmpty();

            Closed closed = connections.closed.poll(25, TimeUnit.SECONDS);

            assertThat(closed).as("정리 통지").isNotNull();
            System.out.println("재시도를 모두 쓴 뒤 마감부터 정리 통지까지(ms): "
                    + TimeUnit.NANOSECONDS.toMillis(closed.at() - connection.deadline()) + ", code=" + closed.code());
            assertThat(full.waiting()).as("채워 둔 작업만 남는다").isEqualTo(1);
            assertThat(scheduler.getScheduledThreadPoolExecutor().getQueue()).isEmpty();
        } finally {
            busy.countDown();
            full.destroy();
        }
    }

    @Test
    void clientDisconnectRemovesTheReservation() throws Exception {
        Blocked connection = blockedConnection(LIMIT_MS);
        connection.reject();
        assertThat(scheduler.getScheduledThreadPoolExecutor().getQueue()).hasSize(1);

        connection.socket.setSoLinger(true, 0); // 종료 프레임 없이 바로 끊는다(RST)
        connection.socket.close();

        assertThat(connections.closed.poll(LIMIT_MS / 2, TimeUnit.MILLISECONDS)).as("마감 전 정리 통지").isNotNull();
        assertThat(scheduler.getScheduledThreadPoolExecutor().getQueue()).isEmpty();
        assertThat(connections.closed.poll(LIMIT_MS + 300, TimeUnit.MILLISECONDS)).isNull();
    }

    @Test
    void clientDisconnectRemovesTheQueuedClose() throws Exception {
        occupyCloserThreads();
        Blocked connection = blockedConnection(LIMIT_MS);
        connection.reject();
        long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (closer.waiting() == 0) { // 마감이 지나 종료 작업이 실행을 기다린다
            assertThat(System.nanoTime()).as("종료 작업 제출").isLessThan(limit);
            Thread.sleep(5);
        }

        connection.socket.setSoLinger(true, 0);
        connection.socket.close();

        assertThat(connections.closed.poll(5, TimeUnit.SECONDS)).as("정리 통지").isNotNull();
        assertThat(closer.waiting()).isZero();
        assertThat(scheduler.getScheduledThreadPoolExecutor().getQueue()).isEmpty();
    }

    private void occupyCloserThreads() throws InterruptedException {
        CountDownLatch started = new CountDownLatch(ChatSessionCloser.THREADS);
        for (int i = 0; i < ChatSessionCloser.THREADS; i++) {
            closer.reserve(Duration.ZERO, () -> {
                started.countDown();
                awaitBusy();
            });
        }
        assertThat(started.await(5, TimeUnit.SECONDS)).as("종료 스레드 점유").isTrue();
    }

    private void awaitBusy() {
        try {
            busy.await(60, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private Blocked blockedConnection(int limitMs) throws Exception {
        return blockedConnection(limitMs, closer);
    }

    /** 받지 않는 클라이언트를 연결하고 서버의 쓰기가 막힐 때까지 보낸다. */
    private Blocked blockedConnection(int limitMs, ChatSessionCloser closer) throws Exception {
        Socket socket = new Socket();
        sockets.add(socket);
        socket.setReceiveBufferSize(4_096);
        socket.connect(new InetSocketAddress("127.0.0.1", port));
        socket.getOutputStream().write(("GET /ws HTTP/1.1\r\nHost: localhost\r\nUpgrade: websocket\r\n"
                + "Connection: Upgrade\r\nSec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n"
                + "Sec-WebSocket-Version: 13\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        InputStream in = socket.getInputStream();
        assertThat(new String(in.readNBytes(12), StandardCharsets.US_ASCII)).isEqualTo("HTTP/1.1 101");
        WebSocketSession raw = connections.opened.poll(5, TimeUnit.SECONDS);
        ErrorThenCloseSession session = ErrorThenCloseSession.decorate(raw, limitMs, 10_000_000, closer);
        Thread writer = new Thread(() -> {
            TextMessage large = new TextMessage("MESSAGE\n\n" + "x".repeat(60_000) + "\0");
            try {
                while (raw.isOpen()) {
                    session.sendMessage(large);
                }
            } catch (IOException | RuntimeException closed) {
                // 연결이 닫혔다
            }
        });
        writer.setDaemon(true);
        writer.start();
        long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (session.getTimeSinceSendStarted() < 100) { // 한 프레임이 100ms 넘게 걸리면 막힌 것이다
            assertThat(System.nanoTime()).as("쓰기 막힘").isLessThan(limit);
            Thread.sleep(5);
        }
        return new Blocked(raw, session, socket);
    }

    private static final class Blocked {
        private final WebSocketSession session;
        private final ErrorThenCloseSession decorated;
        private final Socket socket;
        private long deadline;

        private Blocked(WebSocketSession session, ErrorThenCloseSession decorated, Socket socket) {
            this.session = session;
            this.decorated = decorated;
            this.socket = socket;
        }

        private void reject() throws IOException {
            long left = decorated.getSendTimeLimit() - decorated.getTimeSinceSendStarted();
            deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(Math.max(0, left));
            decorated.sendMessage(ERROR);
            decorated.close(CloseStatus.PROTOCOL_ERROR);
        }

        private long deadline() {
            return deadline;
        }
    }

    private record Closed(String id, int code, long at) {
    }

    static final class Connections {
        private final BlockingQueue<WebSocketSession> opened = new LinkedBlockingQueue<>();
        private final BlockingQueue<Closed> closed = new LinkedBlockingQueue<>();
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebSocket
    @ImportAutoConfiguration({TomcatServletWebServerAutoConfiguration.class, DispatcherServletAutoConfiguration.class,
            WebMvcAutoConfiguration.class})
    static class ServerConfig {

        @Bean
        Connections connections() {
            return new Connections();
        }

        @Bean
        ThreadPoolTaskScheduler closeScheduler() {
            ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
            scheduler.setRemoveOnCancelPolicy(true);
            return scheduler;
        }

        @Bean
        ChatSessionCloser closer(ThreadPoolTaskScheduler closeScheduler) {
            return new ChatSessionCloser(closeScheduler, new ChatLimitWarnings(Clock.systemUTC()));
        }

        @Bean
        WebSocketConfigurer endpoint(Connections connections) {
            return registry -> registry.addHandler(new TextWebSocketHandler() {
                @Override
                public void afterConnectionEstablished(WebSocketSession session) {
                    connections.opened.add(session);
                }

                @Override
                public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
                    ErrorThenCloseSession.connectionClosed(session);
                    connections.closed.add(new Closed(session.getId(), status.getCode(), System.nanoTime()));
                }
            }, "/ws").setAllowedOrigins("*");
        }
    }
}
