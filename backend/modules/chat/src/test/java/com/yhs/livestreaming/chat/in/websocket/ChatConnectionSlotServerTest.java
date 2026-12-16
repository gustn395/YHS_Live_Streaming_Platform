package com.yhs.livestreaming.chat.in.websocket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletResponse;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.tomcat.autoconfigure.servlet.TomcatServletWebServerAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.DispatcherServletAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.handler.TextWebSocketHandler;

/**
 * CH-T051 (3): 자리 반환이 기대는 실제 서버의 동작을 실제 Tomcat으로 확인한다. 핸드셰이크 응답 상태(101·400·429), 연결 성립·종료 콜백의 순서와
 * 횟수, 각 시점의 자리 수를 본다. STOMP·보안 설정은 올리지 않는다(그 조합은 app 통합 테스트 몫).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        classes = ChatConnectionSlotServerTest.ServerConfig.class)
class ChatConnectionSlotServerTest {

    private static final String IP = "203.0.113.7";
    private static final int MAX = 2;

    @Autowired
    private Environment environment;

    @Autowired
    private Events events;

    @Autowired
    private ChatConnectionLimiter limiter;

    @Autowired
    private ThreadPoolTaskScheduler scheduler;

    private final HttpClient http = HttpClient.newHttpClient();

    @BeforeEach
    void startClean() {
        events.queue.clear();
        assertThat(limiter.trackedSubjects()).isZero();
    }

    @AfterEach
    void slotsAreAllReturned() throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (limiter.trackedSubjects() > 0 && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        assertThat(limiter.trackedSubjects()).isZero();
        assertThat(scheduler.getScheduledThreadPoolExecutor().getQueue()).isEmpty();
    }

    private WebSocket open() {
        return http.newWebSocketBuilder().buildAsync(URI.create("ws://localhost:" + port() + "/ws/chat"),
                new WebSocket.Listener() { }).join();
    }

    private String port() {
        return environment.getRequiredProperty("local.server.port");
    }

    @Test
    void responseIs101ThenEstablishedThenClosedExactlyOnce() throws Exception {
        WebSocket socket = open();

        assertThat(events.next()).isEqualTo("response 101, slots 1"); // 성립 전에도 자리가 있다
        assertThat(events.next()).isEqualTo("established, slots 1");

        socket.sendClose(WebSocket.NORMAL_CLOSURE, "").join();

        assertThat(events.next()).isEqualTo("closed 1000, slots 1"); // 처리기가 끝난 뒤 반환한다
        assertThat(events.queue.poll(300, TimeUnit.MILLISECONDS)).isNull();
    }

    @Test
    void abnormalDisconnectAlsoEndsWithOneClosedCallback() throws Exception {
        WebSocket socket = open();
        assertThat(events.next()).startsWith("response 101");
        assertThat(events.next()).startsWith("established");

        socket.abort(); // 종료 프레임 없이 끊는다

        assertThat(events.next()).startsWith("closed 1006");
        assertThat(events.queue.poll(300, TimeUnit.MILLISECONDS)).isNull();
    }

    @Test
    void requestWithoutUpgradeGets400WithoutConnectionCallbacksAndReturnsTheSlot() throws Exception {
        HttpResponse<Void> response = http.send(HttpRequest.newBuilder(
                URI.create("http://localhost:" + port() + "/ws/chat")).GET().build(),
                HttpResponse.BodyHandlers.discarding());

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(events.next()).isEqualTo("response 400, slots 0"); // 응답이 끝나기 전에 이미 반환됐다
        assertThat(events.queue.poll(300, TimeUnit.MILLISECONDS)).isNull();
    }

    @Test
    void handshakeBeyondTheLimitGets429WithoutConnectionCallbacks() throws Exception {
        WebSocket first = open();
        WebSocket second = open();
        for (int i = 0; i < MAX * 2; i++) {
            events.next();
        }

        assertThatThrownBy(this::open).isInstanceOf(CompletionException.class)
                .cause().isInstanceOfSatisfying(WebSocketHandshakeException.class,
                        ex -> assertThat(ex.getResponse().statusCode()).isEqualTo(429));

        assertThat(events.next()).isEqualTo("response 429, slots 2");
        assertThat(events.queue.poll(300, TimeUnit.MILLISECONDS)).isNull();
        first.abort();
        second.abort();
    }

    static final class Events {

        private final BlockingQueue<String> queue = new LinkedBlockingQueue<>();

        private String next() throws InterruptedException {
            String event = queue.poll(5, TimeUnit.SECONDS);
            assertThat(event).as("서버 통지").isNotNull();
            return event;
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebSocket
    @ImportAutoConfiguration({TomcatServletWebServerAutoConfiguration.class, DispatcherServletAutoConfiguration.class,
            WebMvcAutoConfiguration.class})
    static class ServerConfig {

        @Bean
        Events events() {
            return new Events();
        }

        @Bean
        ThreadPoolTaskScheduler slotScheduler() {
            ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
            scheduler.setRemoveOnCancelPolicy(true);
            return scheduler;
        }

        @Bean
        ChatConnectionLimiter limiter(ThreadPoolTaskScheduler slotScheduler) {
            return new ChatConnectionLimiter(MAX, slotScheduler, Duration.ofSeconds(10),
                    new ChatLimitWarnings(Clock.systemUTC()));
        }

        @Bean
        Filter responseStatus(Events events, ChatConnectionLimiter limiter) {
            return (request, response, chain) -> {
                chain.doFilter(request, response);
                events.queue.add("response " + ((HttpServletResponse) response).getStatus() + ", slots "
                        + limiter.inUse(IP));
            };
        }

        @Bean
        WebSocketConfigurer endpoint(Events events, ChatConnectionLimiter limiter) {
            TextWebSocketHandler inner = new TextWebSocketHandler() {
                @Override
                public void afterConnectionEstablished(WebSocketSession session) {
                    events.queue.add("established, slots " + limiter.inUse(IP));
                }

                @Override
                public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
                    events.queue.add("closed " + status.getCode() + ", slots " + limiter.inUse(IP));
                }
            };
            return registry -> registry.addHandler(new ChatConnectionSlotHandler(inner), "/ws/chat")
                    .addInterceptors(new ChatConnectionLimitInterceptor(limiter, (remote, forwarded) -> IP,
                            new ChatLimitWarnings(Clock.systemUTC())))
                    .setAllowedOrigins("*");
        }
    }
}
