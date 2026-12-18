package com.yhs.livestreaming.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.yhs.livestreaming.broadcast.app.BroadcastService;
import com.yhs.livestreaming.chat.app.ChatPresenceService;
import com.yhs.livestreaming.global.security.jwt.AccessTokenIssuer;
import com.yhs.livestreaming.member.app.session.LoginSessionStore;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageHandler;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.broker.DefaultSubscriptionRegistry;
import org.springframework.messaging.simp.broker.SimpleBrokerMessageHandler;
import org.springframework.messaging.support.AbstractMessageChannel;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.ExecutorChannelInterceptor;
import testsupport.AppIntegrationTest;
import testsupport.RawStompClient;

/**
 * CH-T027(CH-D044~CH-D047): 실제 포트 서버·Redis·PostgreSQL에서 채팅 접속자 수를 확인한다. 갱신 신호는 test 프로필에서 자동으로 돌지 않아
 * 테스트가 직접 준다. heartbeat는 끊김을 빨리 확인하려고 300ms로 줄인다(서버는 세 번, 즉 900ms 동안 아무것도 못 받으면 끊는다).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties =
        "chat.websocket.heartbeat-interval=300ms")
@AppIntegrationTest
class ChatPresenceIntegrationTest {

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
    private BroadcastService broadcastService;

    @Autowired
    private ChatPresenceService presence;

    @Autowired
    private HandledFrames handledFrames;

    private ChatSendFixtures f;

    @BeforeEach
    void setUp() {
        f = new ChatSendFixtures(port, jdbc, issuer, sessions, context);
    }

    @AfterEach
    void cleanUp() {
        f.cleanUp();
        redis.delete(redis.keys("auth:*"));
    }

    // ---- 집계 단위 ----

    @Test
    void countsConnectionsNotPeople() throws Exception {
        long broadcast = f.liveBroadcast();
        String token = f.accessToken(f.member("viewer01"));
        assertThat(connections(broadcast)).isZero();

        RawStompClient tab = f.memberReady(token, broadcast);
        f.memberReady(token, broadcast); // 같은 회원의 두 번째 탭
        f.anonymousReady(broadcast);
        awaitConnections(broadcast, 3);

        tab.abort(); // DISCONNECT 없이 끊긴다
        awaitConnections(broadcast, 2);
    }

    @Test
    void duplicateSubscriptionsOfOneConnectionCountOnce() throws Exception {
        long broadcast = f.liveBroadcast();
        long other = f.liveBroadcast();
        RawStompClient viewer = f.anonymousReady(broadcast);
        viewer.subscribeWithReceipt("second", "/topic/chat/" + broadcast, "r-1");
        ChatSendFixtures.assertReceipt(viewer, "r-1");
        viewer.subscribe("other", "/topic/chat/" + other); // receipt 없이도 센다

        awaitConnections(other, 1);
        assertThat(connections(broadcast)).isEqualTo(1);

        viewer.send("UNSUBSCRIBE", Map.of("id", "t"), null);
        viewer.send("UNSUBSCRIBE", Map.of("id", "other"), null);
        awaitConnections(other, 0);
        assertThat(connections(broadcast)).isEqualTo(1);

        viewer.send("UNSUBSCRIBE", Map.of("id", "second"), null);
        awaitConnections(broadcast, 0);
        assertThat(redis.hasKey(key(broadcast))).isFalse();
    }

    @Test
    void idHeldByTheErrorQueueIsCountedOnlyAfterItsRelease() throws Exception {
        long broadcast = f.liveBroadcast();
        long own = f.liveBroadcast();
        long marker = f.liveBroadcast();
        f.anonymousReady(broadcast);
        awaitConnections(broadcast, 1);
        RawStompClient viewer = f.memberReady(f.accessToken(f.member("viewer01")), own); // "e"는 개인 오류 큐가 쓴다

        awaitHandled(SimpMessageType.SUBSCRIBE, "e", // 해제하지 않고 다시 쓴다
                () -> viewer.subscribe("e", "/topic/chat/" + broadcast));
        assertThat(f.topicSubscriptions(broadcast)).as("거부된 구독은 브로커 조회에도 없다").isEqualTo(1);
        viewer.subscribe("m", "/topic/chat/" + marker);
        awaitConnections(marker, 1);
        refreshAndAwaitCompletion(marker);
        assertThat(connections(broadcast)).isEqualTo(1);

        viewer.send("UNSUBSCRIBE", Map.of("id", "e"), null);
        f.awaitErrorQueuesReleased();
        viewer.subscribe("e", "/topic/chat/" + broadcast);
        awaitConnections(broadcast, 2);
    }

    // ---- 조회 캐시를 쓰지 않는 브로커 (CH-D049) ----

    /** 실제 브로커가 등록 기록 registry(CH-D066)를 쓰고, 브로커 설정(조회 캐시 한도 0, selector 없음)이 그 registry에 적용돼 있다. */
    @Test
    void runningBrokerUsesTheRecordedRegistryWithoutLookupCache() {
        Object recorded = context.getBean("chatSubscriptionRegistry");
        assertThat(context.getBean(SimpleBrokerMessageHandler.class).getSubscriptionRegistry())
                .isSameAs(recorded)
                .isInstanceOfSatisfying(DefaultSubscriptionRegistry.class, registry -> {
                    assertThat(registry.getCacheLimit()).isZero();
                    assertThat(registry.getSelectorHeaderName()).isNull();
                });
    }

    /**
     * CH-T053 (1)(2): 쓰고 있는 구독 ID를 다른 방송에 다시 쓰면 브로커는 두 번째 구독을 등록하지 않는다. 먼저 등록된 방송의 집계와 전달은
     * 그대로이고, 거부된 방송에는 세지도 보내지도 않는다. 그 ID를 해제하면 먼저 등록된 방송에서도 빠진다.
     */
    @Test
    void reusedIdKeepsTheFirstBroadcastCountedAndDeliveredOnlyThere() throws Exception {
        long first = f.liveBroadcast();
        long second = f.liveBroadcast();
        long marker = f.liveBroadcast();
        RawStompClient viewer = f.anonymousReady(first); // "t"
        RawStompClient sender = f.memberReady(f.accessToken(f.member("sender01")), second);
        awaitConnections(first, 1);

        awaitHandled(SimpMessageType.SUBSCRIBE, "t", () -> viewer.subscribe("t", "/topic/chat/" + second));
        viewer.subscribe("m", "/topic/chat/" + marker); // 앞 신호까지 처리됐음을 아는 표지
        awaitConnections(marker, 1);
        refreshAndAwaitCompletion(marker);
        assertThat(connections(first)).isEqualTo(1);
        assertThat(connections(second)).as("거부된 구독은 세지 않는다").isEqualTo(1); // 보낸 사람만

        ChatSendFixtures.send(sender, second, ChatSendFixtures.body(UUID.randomUUID(), "두 번째 방송"));
        ChatSendFixtures.assertChatMessage(sender, second, "두 번째 방송");
        ChatSendFixtures.assertNothing(viewer);
        sender.subscribe("f", "/topic/chat/" + first);
        f.awaitExtraTopicSubscription(first);
        ChatSendFixtures.send(sender, first, ChatSendFixtures.body(UUID.randomUUID(), "첫 방송"));
        ChatSendFixtures.assertChatMessage(viewer, first, "첫 방송");
        ChatSendFixtures.assertChatMessage(sender, first, "첫 방송");
        ChatSendFixtures.assertNothing(viewer); // 한 번만 받는다

        viewer.send("UNSUBSCRIBE", Map.of("id", "t"), null);
        awaitConnections(first, 1); // 보낸 사람의 "f"만 남는다
        assertThat(connections(second)).isEqualTo(1);
    }

    @Test
    void rejectedSubscriptionReceivesNoMessageUntilItsIdIsReleased() throws Exception {
        long broadcast = f.liveBroadcast();
        long own = f.liveBroadcast();
        RawStompClient rejected = f.memberReady(f.accessToken(f.member("viewer01")), own); // "e"는 개인 오류 큐가 쓴다
        RawStompClient sender = f.memberReady(f.accessToken(f.member("sender01")), broadcast);
        awaitHandled(SimpMessageType.SUBSCRIBE, "e", () -> rejected.subscribe("e", "/topic/chat/" + broadcast));

        ChatSendFixtures.send(sender, broadcast, ChatSendFixtures.body(UUID.randomUUID(), "등록된 구독만"));
        ChatSendFixtures.assertChatMessage(sender, broadcast, "등록된 구독만");
        ChatSendFixtures.assertNothing(rejected);

        UUID key = UUID.randomUUID();
        ChatSendFixtures.send(rejected, own, ChatSendFixtures.body(key, " ")); // 먼저 등록된 개인 오류 큐는 그대로 쓴다
        ChatSendFixtures.assertPersonalError(rejected, "COMMON_INVALID_INPUT", key);
        ChatSendFixtures.assertNothing(sender);

        awaitHandled(SimpMessageType.UNSUBSCRIBE, "e",
                () -> rejected.send("UNSUBSCRIBE", Map.of("id", "e"), null));
        awaitHandled(SimpMessageType.SUBSCRIBE, "e", () -> rejected.subscribe("e", "/topic/chat/" + broadcast));
        ChatSendFixtures.send(sender, broadcast, ChatSendFixtures.body(UUID.randomUUID(), "해제 뒤"));
        ChatSendFixtures.assertChatMessage(rejected, broadcast, "해제 뒤");
    }

    @Test
    void connectionWithoutChatSubscriptionIsNotCounted() throws Exception {
        long broadcast = f.liveBroadcast();
        f.anonymousConnected();
        f.anonymousReady(broadcast);

        awaitConnections(broadcast, 1);
        // 앞 테스트에서 끊긴 연결의 키는 조금 늦게 지워진다. 그 키까지 정리되고 이 방송의 키만 남아야 한다
        Instant limit = Instant.now().plus(Duration.ofSeconds(10));
        while (!Set.of(key(broadcast)).equals(redis.keys("chat:presence:*")) && Instant.now().isBefore(limit)) {
            Thread.sleep(50);
        }
        assertThat(redis.keys("chat:presence:*")).containsExactly(key(broadcast));
    }

    @Test
    void rejectedSubscriptionsAreNotCounted() throws Exception {
        long broadcast = f.liveBroadcast();
        long deleted = f.broadcast("ENDED", true);
        RawStompClient beforeConnect = RawStompClient.open(port, ChatSendFixtures.ORIGIN, "XSRF-TOKEN=" + csrf);
        RawStompClient toDeleted = f.anonymousConnected();
        try {
            beforeConnect.subscribe("t", "/topic/chat/" + broadcast); // CONNECT 전 구독
            ChatSendFixtures.assertErrorAndClosed(beforeConnect, "AUTH_ACCESS_DENIED");
            toDeleted.subscribe("t", "/topic/chat/" + deleted);
            assertThat(toDeleted.next().command()).isEqualTo("ERROR");
            toDeleted.awaitClose();
        } finally {
            beforeConnect.abort();
        }

        // 뒤에 온 다른 방송의 구독이 기록됐으면 작업 스레드는 앞선 신호까지 처리한 뒤다
        long other = f.liveBroadcast();
        f.anonymousReady(other);
        awaitConnections(other, 1);
        assertThat(redis.hasKey(key(broadcast))).isFalse();
        assertThat(redis.hasKey(key(deleted))).isFalse();
    }

    @Test
    void recordsHoldOnlyServerSessionIdsAndExpire() throws Exception {
        long broadcast = f.liveBroadcast();
        long member = f.member("viewer01");
        f.memberReady(f.accessToken(member), broadcast);
        awaitConnections(broadcast, 1);

        assertThat(redis.opsForZSet().range(key(broadcast), 0, -1)).singleElement().asString()
                .doesNotContain("viewer01").doesNotContain("WsSend" + member);
        assertThat(redis.getExpire(key(broadcast))).isBetween(1L, 60L);
    }

    // ---- 조회 API ----

    @ParameterizedTest
    @ValueSource(strings = {"READY", "LIVE", "INTERRUPTED", "ENDED"})
    void everyStateReportsTheRealCount(String state) throws Exception {
        long broadcast = f.broadcast(state, false);
        f.anonymousReady(broadcast);
        awaitConnections(broadcast, 1);

        HttpResponse<String> response = get(broadcast + "/chats/connections");
        assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/json");
        Map<String, Object> body = JsonPath.read(response.body(), "$");
        assertThat(body).containsOnlyKeys("broadcastId", "connectionCount");
        assertThat(((Number) body.get("broadcastId")).longValue()).isEqualTo(broadcast);
    }

    @Test
    void missingAndDeletedBroadcastsAreNotFound() throws Exception {
        for (String id : List.of("999999999", Long.toString(f.broadcast("ENDED", true)))) {
            HttpResponse<String> response = get(id + "/chats/connections");
            assertThat(response.statusCode()).isEqualTo(404);
            assertThat((String) JsonPath.read(response.body(), "$.code")).isEqualTo("BROADCAST_NOT_FOUND");
        }
    }

    @Test
    void outOfRangeBroadcastIdIsInvalidInput() throws Exception {
        HttpResponse<String> response = get("9223372036854775808/chats/connections");

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat((String) JsonPath.read(response.body(), "$.code")).isEqualTo("COMMON_INVALID_INPUT");
    }

    @Test
    void onlyTheExactGetPathIsPublic() throws Exception {
        long broadcast = f.liveBroadcast();

        assertThat(get(broadcast + "/chats/connections").statusCode()).isEqualTo(200);
        for (String path : List.of("/chats/connections/", "/chats/connections/x", "/chats/connectionsx",
                "/chats/connection")) {
            assertThat(get(broadcast + path).statusCode()).as(path).isEqualTo(401);
        }
        assertThat(get("abc/chats/connections").statusCode()).isEqualTo(401);
        for (String method : List.of("POST", "PUT", "PATCH", "DELETE")) {
            HttpRequest request = HttpRequest.newBuilder(uri(broadcast + "/chats/connections"))
                    .method(method, HttpRequest.BodyPublishers.noBody()).build();
            assertThat(HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.discarding()).statusCode())
                    .as(method).isIn(401, 403);
        }
    }

    // ---- 방송 삭제 ----

    @Test
    void deletedBroadcastStopsBeingTrackedButConnectionsStay() throws Exception {
        long broadcast = f.broadcast("ENDED", false);
        long other = f.liveBroadcast();
        RawStompClient viewer = f.anonymousReady(broadcast);
        viewer.subscribe("other", "/topic/chat/" + other);
        awaitConnections(broadcast, 1);
        awaitConnections(other, 1);

        broadcastService.delete(broadcast, f.ownerOf(broadcast));
        awaitNoKey(broadcast);
        refreshAndAwaitCompletion(other);

        assertThat(redis.hasKey(key(broadcast))).isFalse();
        assertThat(viewer.isClosed()).isFalse();
        assertThat(connections(other)).isEqualTo(1);
    }

    @Test
    void lostDeleteEventIsHandledByTheNextRefresh() throws Exception {
        long broadcast = f.broadcast("ENDED", false);
        RawStompClient viewer = f.anonymousReady(broadcast);
        awaitConnections(broadcast, 1);
        jdbc.update("UPDATE broadcasts SET deleted_at = now() WHERE id = ?", broadcast); // 이벤트 없이 삭제

        presence.requestRefresh();

        awaitNoKey(broadcast);
        assertThat(viewer.isClosed()).isFalse();
    }

    @Test
    void refreshRestoresRecordsLostFromRedis() throws Exception {
        long broadcast = f.liveBroadcast();
        f.anonymousReady(broadcast);
        awaitConnections(broadcast, 1);
        redis.delete(key(broadcast));
        assertThat(connections(broadcast)).isZero();

        presence.requestRefresh();

        awaitConnections(broadcast, 1);
    }

    // ---- heartbeat(CH-D046 (3)) ----

    @Test
    void silentConnectionWithHeartbeatIsClosedAndLeaves() throws Exception {
        long broadcast = f.liveBroadcast();
        RawStompClient viewer = RawStompClient.open(port, ChatSendFixtures.ORIGIN, "XSRF-TOKEN=" + csrf);
        try {
            viewer.connect(csrf, "300,300");
            RawStompClient.Frame connected = viewer.next();
            assertThat(connected.command()).isEqualTo("CONNECTED");
            assertThat(connected.header("heart-beat")).isEqualTo("300,300");
            viewer.subscribe("t", "/topic/chat/" + broadcast);
            // 먼저 세어진 것을 확인해야 아래 0이 "빠졌다"는 뜻이 된다. 기록은 병합 간격(1초)만큼 밀릴 수 있어 침묵 제한(900ms)보다
            // 늦을 수 있으므로, 세어질 때까지는 heartbeat를 보낸다
            awaitConnections(broadcast, 1, viewer::sendHeartbeat);

            // 이제 아무것도 보내지 않는다(소켓은 열어 둔다). 서버가 끊김을 알아내 연결을 닫고 기록도 지운다
            viewer.awaitClose();
            awaitConnections(broadcast, 0);
        } finally {
            viewer.abort();
        }
    }

    @Test
    void connectionWithoutHeartbeatStaysOpen() throws Exception {
        long broadcast = f.liveBroadcast();
        RawStompClient viewer = f.anonymousReady(broadcast); // heart-beat:0,0
        awaitConnections(broadcast, 1);

        Thread.sleep(2_000); // 서버가 침묵을 끊는 시간(900ms)의 두 배

        assertThat(viewer.isClosed()).isFalse();
        assertThat(connections(broadcast)).isEqualTo(1);
    }

    private String csrf;

    @BeforeEach
    void issueCsrf() throws Exception {
        csrf = RawStompClient.issueCsrf(port);
    }

    // ---- 도구 ----

    private static String key(long broadcastId) {
        return "chat:presence:" + broadcastId;
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + "/api/v1/broadcasts/" + path);
    }

    private HttpResponse<String> get(String path) throws Exception {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(uri(path)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private long connections(long broadcastId) throws Exception {
        HttpResponse<String> response = get(broadcastId + "/chats/connections");
        assertThat(response.statusCode()).isEqualTo(200);
        return ((Number) JsonPath.read(response.body(), "$.connectionCount")).longValue();
    }

    private void awaitConnections(long broadcastId, long expected) throws Exception {
        awaitConnections(broadcastId, expected, () -> { });
    }

    private void awaitConnections(long broadcastId, long expected, Runnable whileWaiting) throws Exception {
        Instant limit = Instant.now().plus(Duration.ofSeconds(10));
        while (connections(broadcastId) != expected && Instant.now().isBefore(limit)) {
            whileWaiting.run();
            Thread.sleep(50);
        }
        assertThat(connections(broadcastId)).isEqualTo(expected);
    }

    /**
     * 전체 갱신 한 회차가 끝날 때까지 기다린다. 지운 {@code tracked}의 기록이 다시 생기면 그 회차가 쓰는 중이고, 작업 스레드가 하나이므로 같은
     * 일을 한 번 더 확인하면 첫 회차는 남은 방송까지 모두 끝난 것이다.
     */
    private void refreshAndAwaitCompletion(long tracked) throws Exception {
        for (int round = 0; round < 2; round++) {
            redis.delete(key(tracked));
            presence.requestRefresh();
            awaitConnections(tracked, 1);
        }
    }

    /**
     * {@code action}이 보낸 그 ID의 프레임을 브로커와 접속 집계가 모두 처리할 때까지 기다린다. 거부된 구독은 브로커 조회로 확인할 수 없어 처리
     * 완료를 직접 본다.
     */
    private void awaitHandled(SimpMessageType type, String subscriptionId, Runnable action) throws Exception {
        CountDownLatch handled = handledFrames.expect(type, subscriptionId);
        action.run();
        assertThat(handled.await(10, TimeUnit.SECONDS)).as("브로커 처리 완료").isTrue();
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ProbeConfiguration {

        @Bean
        static HandledFrames handledFrames() {
            return new HandledFrames();
        }
    }

    /**
     * 실행 중인 채널의 인터셉터를 바꾸지 않으려고 인바운드 채널이 만들어질 때 한 번 건다. 처리 뒤 알림은 인터셉터의 역순이라, 맨 앞에 두어 접속
     * 집계 다음에 불리게 한다.
     */
    static class HandledFrames implements ExecutorChannelInterceptor, BeanPostProcessor {

        @Override
        public Object postProcessAfterInitialization(Object bean, String beanName) {
            if (beanName.equals("clientInboundChannel") && bean instanceof AbstractMessageChannel inbound) {
                List<ChannelInterceptor> interceptors = new ArrayList<>(inbound.getInterceptors());
                interceptors.add(0, this);
                inbound.setInterceptors(interceptors);
            }
            return bean;
        }

        private record Expected(SimpMessageType type, String subscriptionId, CountDownLatch handled) {
        }

        private volatile Expected expected;

        CountDownLatch expect(SimpMessageType type, String subscriptionId) {
            CountDownLatch handled = new CountDownLatch(1);
            expected = new Expected(type, subscriptionId, handled);
            return handled;
        }

        @Override
        public void afterMessageHandled(Message<?> message, MessageChannel channel, MessageHandler handler,
                                        Exception failure) {
            Expected now = expected;
            if (now != null && handler instanceof SimpleBrokerMessageHandler
                    && SimpMessageHeaderAccessor.getMessageType(message.getHeaders()) == now.type()
                    && now.subscriptionId().equals(SimpMessageHeaderAccessor.getSubscriptionId(message.getHeaders()))) {
                now.handled().countDown();
            }
        }
    }

    private void awaitNoKey(long broadcastId) throws Exception {
        Instant limit = Instant.now().plus(Duration.ofSeconds(10));
        while (Boolean.TRUE.equals(redis.hasKey(key(broadcastId))) && Instant.now().isBefore(limit)) {
            Thread.sleep(50);
        }
        assertThat(redis.hasKey(key(broadcastId))).isFalse();
    }
}
