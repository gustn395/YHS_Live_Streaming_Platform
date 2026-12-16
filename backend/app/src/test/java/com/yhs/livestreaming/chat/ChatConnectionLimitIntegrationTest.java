package com.yhs.livestreaming.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.global.auth.AuthCookieNames;
import com.yhs.livestreaming.global.security.jwt.AccessTokenIssuer;
import com.yhs.livestreaming.member.app.session.LoginSessionStore;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import testsupport.AppIntegrationTest;
import testsupport.RawStompClient;
import testsupport.RawStompClient.HandshakeRejected;

/**
 * CH-T050·CH-T051: 실제 포트 서버에서 구독·연결 제한(CH-D054, CH-D055). 테스트 클라이언트를 신뢰 프록시로 두고 {@code X-Forwarded-For}로
 * 여러 IP를 만든다. 자리 반환이
 * 기대는 실제 순서(101 응답 → 연결 성립 → 종료)는 chat 모듈 {@code ChatConnectionSlotServerTest}가 실제 Tomcat으로 확인한다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "chat.websocket.max-connections-per-ip=3", "chat.websocket.max-subscriptions-per-connection=2",
        "member.client-ip.trusted-proxies=127.0.0.1/32,::1/128"})
@AppIntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class ChatConnectionLimitIntegrationTest {

    private static final int MAX = 3;
    private static final int MAX_SUBSCRIPTIONS = 2; // 허용 최솟값. 기본값(20)이 아닌 설정이 실제로 적용되는지도 본다
    private static int nextIp;

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private AccessTokenIssuer issuer;

    @Autowired
    private LoginSessionStore sessions;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private ApplicationContext context;

    @Autowired
    @Qualifier("messageBrokerTaskScheduler")
    private ThreadPoolTaskScheduler brokerScheduler;

    private final List<RawStompClient> clients = new ArrayList<>();
    /** 테스트마다 다른 IP를 써서 앞 테스트의 연결이 늦게 끝나도 영향을 받지 않는다. */
    private String client;
    private ChatSendFixtures f;

    @BeforeEach
    void setUp() {
        f = new ChatSendFixtures(port, jdbc, issuer, sessions, context);
        client = "198.51.100." + (++nextIp);
    }

    @AfterEach
    void cleanUp() {
        clients.forEach(RawStompClient::abort);
        f.cleanUp();
        redis.delete(redis.keys("auth:*"));
    }

    private RawStompClient open(String ip) {
        return open(ip, null);
    }

    private RawStompClient open(String ip, String cookie) {
        RawStompClient opened = RawStompClient.open(port, ChatSendFixtures.ORIGIN, cookie,
                Map.of("X-Forwarded-For", ip));
        synchronized (clients) {
            clients.add(opened);
        }
        return opened;
    }

    private void assertTooMany(String ip) {
        assertThatThrownBy(() -> open(ip)).isInstanceOfSatisfying(HandshakeRejected.class,
                rejected -> assertThat(rejected.status()).isEqualTo(429));
    }

    private void fill(String ip) {
        for (int i = 0; i < MAX; i++) {
            open(ip);
        }
        assertTooMany(ip);
    }

    /** 서버가 종료를 처리할 때까지 다시 시도한다. 상한에 걸린 시도는 자리를 쓰지 않는다. */
    private RawStompClient openWhenReleased(String ip) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (true) {
            try {
                return open(ip);
            } catch (HandshakeRejected rejected) {
                assertThat(rejected.status()).isEqualTo(429);
                assertThat(System.nanoTime()).as("자리가 반환되지 않았다").isLessThan(deadline);
                Thread.sleep(20);
            }
        }
    }

    // ---- 핸드셰이크 실패와 예약 정리

    @Test
    void handshakesWithoutUpgradeHoldNoSlot() throws Exception {
        for (int i = 0; i < MAX + 2; i++) {
            assertThat(plainGet(ChatSendFixtures.ORIGIN)).isEqualTo(400); // Upgrade가 아닌 요청
            assertThat(plainGet("https://evil.test")).isEqualTo(403); // 허용되지 않은 출처
        }

        fill(client); // 상한까지 모두 열린다
    }

    @Test
    void waitingTimeoutsAreRemovedFromTheBrokerSchedulerOnceEstablished() throws Exception {
        assertThat(brokerScheduler.getScheduledThreadPoolExecutor().getRemoveOnCancelPolicy()).isTrue();
        int before = brokerScheduler.getScheduledThreadPoolExecutor().getQueue().size();

        for (int i = 0; i < 20; i++) {
            open("203.0.113." + (100 + i));
        }

        long deadline = System.nanoTime() + Duration.ofSeconds(3).toNanos(); // 대기 시간(10초)보다 짧다
        while (brokerScheduler.getScheduledThreadPoolExecutor().getQueue().size() > before
                && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        assertThat(brokerScheduler.getScheduledThreadPoolExecutor().getQueue().size()).isLessThanOrEqualTo(before);
    }

    // ---- CH-T051

    @Test
    void connectionsOfOneIpAreLimitedRegardlessOfLogin(CapturedOutput output) throws Exception {
        String token = f.accessToken(f.member("viewer01"));
        open(client);
        open(client, AuthCookieNames.ACCESS_TOKEN + "=" + token);
        RawStompClient last = open(client);

        assertTooMany(client);
        open("203.0.113.9"); // 다른 IP에는 영향이 없다
        assertThat(output.getAll()).doesNotContain(client).doesNotContain(token);

        last.abort(); // 비정상 단절
        openWhenReleased(client);
        assertTooMany(client);
    }

    @Test
    void slotIsReturnedAfterDisconnectAndAfterAnErrorClose() throws Exception {
        String csrf = RawStompClient.issueCsrf(port);
        open(client);
        RawStompClient normal = open(client, "XSRF-TOKEN=" + csrf);
        RawStompClient rejected = open(client, "XSRF-TOKEN=" + csrf);
        assertTooMany(client);

        normal.connect(csrf);
        assertThat(normal.next().command()).isEqualTo("CONNECTED");
        normal.send("DISCONNECT", Map.of(), null);
        normal.abort();
        rejected.connect("wrong"); // 서버가 ERROR를 보내고 끊는다
        ChatSendFixtures.assertErrorAndClosed(rejected, "AUTH_CSRF_INVALID");

        openWhenReleased(client);
        openWhenReleased(client);
        assertTooMany(client);
    }

    @Test
    void addressesInTheSameIpv6Slash64ShareTheLimit() {
        open("2001:db8:aa:bb::1");
        open("2001:db8:aa:bb::2");
        open("2001:db8:aa:bb:ffff::3");

        assertTooMany("2001:db8:aa:bb::4");
        open("2001:db8:aa:bc::1");
    }

    @Test
    void concurrentHandshakesNeverExceedTheLimit() throws Exception {
        int threads = 12;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            CyclicBarrier start = new CyclicBarrier(threads);
            List<Future<Integer>> statuses = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                statuses.add(pool.submit(() -> {
                    start.await();
                    try {
                        open(client);
                        return 101;
                    } catch (HandshakeRejected rejected) {
                        return rejected.status();
                    }
                }));
            }
            List<Integer> results = new ArrayList<>();
            for (Future<Integer> status : statuses) {
                results.add(status.get());
            }
            assertThat(results).containsOnly(101, 429);
            assertThat(results).filteredOn(status -> status == 101).hasSize(MAX);
        } finally {
            pool.shutdownNow();
        }
    }

    // ---- CH-T050

    @Test
    void loggedInConnectionCompletesAtTheMinimumSubscriptionLimit() throws Exception {
        long broadcast = f.liveBroadcast();

        f.memberReadyInScreenOrder(f.accessToken(f.member("viewer02")), broadcast); // 개인 오류 큐와 Topic이 모두 등록된다
    }

    @Test
    void connectionIsClosedAfterTheSubscriptionLimitAndItsSubscriptionsAreRemoved() throws Exception {
        long broadcast = f.liveBroadcast();
        RawStompClient viewer = f.anonymousConnected();
        for (int i = 1; i <= MAX_SUBSCRIPTIONS; i++) {
            viewer.subscribeWithReceipt("s" + i, "/topic/chat/" + broadcast, "r" + i);
            ChatSendFixtures.assertReceipt(viewer, "r" + i);
            if (i % 2 == 0) {
                viewer.send("UNSUBSCRIBE", Map.of("id", "s" + i), null); // 해제해도 횟수는 줄지 않는다
            }
        }
        assertThat(f.topicSubscriptions(broadcast)).isPositive();

        viewer.subscribe("over", "/topic/chat/" + broadcast);

        ChatSendFixtures.assertErrorAndClosed(viewer, "COMMON_TOO_MANY_REQUESTS");
        awaitNoTopicSubscription(broadcast);

        RawStompClient again = f.anonymousConnected(); // 다시 연결하면 처음부터 센다(수용한 한계)
        again.subscribeWithReceipt("s1", "/topic/chat/" + broadcast, "again");
        ChatSendFixtures.assertReceipt(again, "again");
    }

    private void awaitNoTopicSubscription(long broadcast) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (f.topicSubscriptions(broadcast) > 0 && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        assertThat(f.topicSubscriptions(broadcast)).isZero();
    }

    private int plainGet(String origin) throws Exception {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(
                        URI.create("http://localhost:" + port + "/ws/chat")).header("Origin", origin)
                .header("X-Forwarded-For", client).GET().build(), HttpResponse.BodyHandlers.discarding()).statusCode();
    }
}
