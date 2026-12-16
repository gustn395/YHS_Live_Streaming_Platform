package com.yhs.livestreaming.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.yhs.livestreaming.global.security.jwt.AccessTokenIssuer;
import com.yhs.livestreaming.member.app.session.LoginSessionStore;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.scheduling.TaskScheduler;
import org.testcontainers.containers.GenericContainer;
import testsupport.AppIntegrationTest;
import testsupport.RawStompClient;
import testsupport.RawStompClient.Frame;

/**
 * CH-T027(CH-D046 (1)·CH-D048): 자동 갱신을 켠 채 Redis 컨테이너를 일시정지해, 접속 집계만 멈추고 채팅 수신·구독과 공용 스케줄러의 다른
 * 작업은 이어지는지, 복구 뒤 다시 기록되는지 확인한다. 자기 컨텍스트·Redis 컨테이너를 쓴다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.data.redis.timeout=1s",
        "spring.data.redis.connect-timeout=300ms",
        "chat.presence.enabled=true",
        "chat.presence.ttl=2s",
        "chat.presence.refresh-interval=300ms"})
@AppIntegrationTest
class ChatPresenceOutageIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private AccessTokenIssuer issuer;

    @Autowired
    private LoginSessionStore sessions;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private GenericContainer<?> redisContainer;

    @Autowired
    private SimpMessagingTemplate broker;

    @Autowired
    @Qualifier("taskScheduler")
    private TaskScheduler sharedScheduler;

    private ChatSendFixtures f;
    private boolean paused;

    @BeforeEach
    void setUp() {
        f = new ChatSendFixtures(port, jdbc, issuer, sessions, context);
    }

    @AfterEach
    void cleanUp() {
        resume();
        f.cleanUp();
    }

    private void pause() {
        redisContainer.getDockerClient().pauseContainerCmd(redisContainer.getContainerId()).exec();
        paused = true;
    }

    private void resume() {
        if (paused) {
            redisContainer.getDockerClient().unpauseContainerCmd(redisContainer.getContainerId()).exec();
            paused = false;
        }
    }

    @Test
    void automaticRefreshKeepsALiveConnectionPastItsTtl() throws Exception {
        long broadcast = f.liveBroadcast();
        f.anonymousReady(broadcast);
        awaitConnections(broadcast, 1L);

        Thread.sleep(3_000); // 만료 시간(2초)보다 길다

        assertThat(connections(broadcast)).isEqualTo(1L);
    }

    @Test
    void outageStopsOnlyTheCount() throws Exception {
        long broadcast = f.liveBroadcast();
        RawStompClient before = f.anonymousReady(broadcast);
        awaitConnections(broadcast, 1L);
        pause();

        AtomicLong lastRun = new AtomicLong(System.nanoTime());
        AtomicLong longestGap = new AtomicLong();
        AtomicInteger runs = new AtomicInteger();
        ScheduledFuture<?> probe = sharedScheduler.scheduleWithFixedDelay(() -> {
            long now = System.nanoTime();
            longestGap.accumulateAndGet(now - lastRun.getAndSet(now), Math::max);
            runs.incrementAndGet();
        }, Duration.ofMillis(50));
        try {
            assertThat(connections(broadcast)).isNull(); // 200 + null
            RawStompClient during = f.anonymousReady(broadcast); // 장애 중에도 구독된다
            broker.convertAndSend("/topic/chat/" + broadcast, (Object) "{\"type\":\"PING\"}");
            for (RawStompClient client : new RawStompClient[] {before, during}) {
                Frame message = client.next();
                assertThat(message.command()).isEqualTo("MESSAGE");
                assertThat(message.body()).contains("PING");
            }
            Thread.sleep(3_000); // 갱신 신호가 여러 번 나가는 동안 본다
            assertThat(before.isClosed()).isFalse();
            assertThat(during.isClosed()).isFalse();
        } finally {
            probe.cancel(false);
        }
        longestGap.accumulateAndGet(System.nanoTime() - lastRun.get(), Math::max); // 마지막 실행 뒤 멈춘 시간도 본다
        assertThat(runs).hasPositiveValue();
        // Redis 제한 시간(1초)을 공용 스케줄러가 기다렸다면 다른 작업의 간격이 1초를 넘는다
        assertThat(Duration.ofNanos(longestGap.get())).isLessThan(Duration.ofMillis(700));

        resume();

        awaitConnections(broadcast, 2L); // 장애 중에 들어온 연결도 다음 갱신에서 기록된다
    }

    private Long connections(long broadcastId) throws Exception {
        HttpResponse<String> response = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(
                "http://localhost:" + port + "/api/v1/broadcasts/" + broadcastId + "/chats/connections")).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        Map<String, Object> body = JsonPath.read(response.body(), "$");
        assertThat(body).containsOnlyKeys("broadcastId", "connectionCount"); // null이어도 필드는 있다
        Object count = body.get("connectionCount");
        return count == null ? null : ((Number) count).longValue();
    }

    private void awaitConnections(long broadcastId, Long expected) throws Exception {
        Instant limit = Instant.now().plusSeconds(15);
        while (!expected.equals(connections(broadcastId)) && Instant.now().isBefore(limit)) {
            Thread.sleep(100);
        }
        assertThat(connections(broadcastId)).isEqualTo(expected);
    }
}
