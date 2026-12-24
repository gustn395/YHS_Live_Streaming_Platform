package com.yhs.livestreaming.chat;

import static com.yhs.livestreaming.chat.ChatSendFixtures.assertChatMessage;
import static com.yhs.livestreaming.chat.ChatSendFixtures.assertMessageDeleted;
import static com.yhs.livestreaming.chat.ChatSendFixtures.assertNothing;
import static com.yhs.livestreaming.chat.ChatSendFixtures.assertPersonalError;
import static com.yhs.livestreaming.chat.ChatSendFixtures.assertReceipt;
import static com.yhs.livestreaming.chat.ChatSendFixtures.assertStatusNotice;
import static com.yhs.livestreaming.chat.ChatSendFixtures.body;
import static com.yhs.livestreaming.chat.ChatSendFixtures.messageIds;
import static com.yhs.livestreaming.chat.ChatSendFixtures.nextSendResult;
import static com.yhs.livestreaming.chat.ChatSendFixtures.receiveByType;
import static com.yhs.livestreaming.chat.ChatSendFixtures.send;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.reset;

import com.jayway.jsonpath.JsonPath;
import com.yhs.livestreaming.broadcast.app.api.BroadcastTransitionApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastTransitionResult;
import com.yhs.livestreaming.chat.app.ChatDeliveryBacklog;
import com.yhs.livestreaming.chat.app.ChatSendRejectedException;
import com.yhs.livestreaming.chat.app.ChatSendResult;
import com.yhs.livestreaming.chat.app.ChatSendService;
import com.yhs.livestreaming.chat.in.websocket.ChatClosingState;
import com.yhs.livestreaming.global.auth.AuthCookieNames;
import com.yhs.livestreaming.global.security.jwt.AccessTokenIssuer;
import com.yhs.livestreaming.member.app.session.LoginSessionStore;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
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
import org.springframework.messaging.support.AbstractMessageChannel;
import org.springframework.messaging.support.ExecutorChannelInterceptor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketTransportRegistration;
import org.springframework.web.socket.handler.WebSocketHandlerDecorator;
import org.springframework.web.socket.handler.WebSocketSessionDecorator;
import org.springframework.web.socket.messaging.SubProtocolWebSocketHandler;
import testsupport.AppIntegrationTest;
import testsupport.RawStompClient;
import testsupport.RawStompClient.Frame;

/**
 * CH-T052 (1)~(6): outbound 과부하 보호(CH-D062~CH-D064). 작은 상한으로 SEND 거부·최종 대기열 상한·느린 연결 종료를 하나씩 발동시킨다.
 * 전송 스레드나 한 연결의 쓰기를 latch로 멈춰 순서를 정하고, 모든 대기는 제한 시간이 있으며 테스트가 실패해도 멈춤을 푼다.
 *
 * <p>공용 실행기 {@code applicationTaskExecutor}를 일부러 등록한다. Spring Boot가 채널 실행기를 이것으로 바꾸려 해도 채팅 전용 실행기가
 * 쓰이는지 함께 본다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "chat.outbound.send-reject-threshold=2", "chat.outbound.queue-capacity=4",
        "chat.outbound.session-buffer-size=2000B",
        "chat.rate-limit.short.limit=50", "chat.rate-limit.long.limit=100"}) // 전송 제한이 순서를 흔들지 않게
@AppIntegrationTest
class ChatOutboundOverloadIntegrationTest {

    private static final int REJECT_THRESHOLD = 2;
    private static final int QUEUE_CAPACITY = 4;
    private static final long WAIT_SECONDS = 10;
    /** 멈춤을 풀지 못했을 때 스스로 풀리는 시간. */
    private static final long HOLD_LIMIT_SECONDS = 30;
    private static final String POOL_THREAD = "clientOutboundChannel-";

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
    private ChatDeliveryBacklog backlog;

    @Autowired
    private BroadcastTransitionApi transitions;

    @Autowired
    private SessionHold sessionHold;

    @Autowired
    @Qualifier("clientOutboundChannelExecutor")
    private Executor outboundExecutor;

    @MockitoSpyBean
    private ChatSendService sends;

    private final HandledDeliveries handled = new HandledDeliveries();
    private ChatSendFixtures f;
    private CountDownLatch poolRelease;

    @BeforeEach
    void setUp() {
        f = new ChatSendFixtures(port, jdbc, issuer, sessions, context);
        outbound().addInterceptor(handled);
    }

    @AfterEach
    void cleanUp() {
        releasePool();
        sessionHold.release();
        outbound().removeInterceptor(handled);
        reset(sends);
        f.cleanUp();
        redis.delete(redis.keys("auth:*"));
    }

    // ---- 도구 ----

    @TestConfiguration(proxyBeanMethods = false)
    static class OverloadTestConfig {

        @Bean
        ThreadPoolTaskExecutor applicationTaskExecutor() {
            ThreadPoolTaskExecutor shared = new ThreadPoolTaskExecutor();
            shared.setCorePoolSize(8);
            shared.setThreadNamePrefix("shared-");
            return shared;
        }

        @Bean
        SessionHold sessionHold() {
            return new SessionHold();
        }

        @Bean
        WebSocketMessageBrokerConfigurer sessionHoldConfigurer(SessionHold hold) {
            return new WebSocketMessageBrokerConfigurer() {
                @Override
                public void configureWebSocketTransport(WebSocketTransportRegistration registration) {
                    registration.addDecoratorFactory(hold::decorate);
                }
            };
        }
    }

    /** 고른 연결 하나의 실제 소켓 쓰기를 멈춘다. 버퍼 한도 검사는 이 바깥의 운영 코드가 그대로 한다. */
    static final class SessionHold {
        /** 멈춘 쓰기. 시작 시각은 운영 코드가 전송 시작을 기록한 바로 뒤다. */
        record HeldWrite(String frame, long startedNanos) {
        }

        private volatile String lastSessionId;
        private volatile String heldSessionId;
        private volatile CountDownLatch entered = new CountDownLatch(1);
        private volatile HeldWrite firstHeld;
        private volatile CountDownLatch released = new CountDownLatch(1);
        private volatile CountDownLatch errorRequested = new CountDownLatch(1);
        private volatile CountDownLatch requestAfterRejection = new CountDownLatch(1);
        private volatile boolean openAfterRejection;

        WebSocketHandler decorate(WebSocketHandler handler) {
            return new WebSocketHandlerDecorator(handler) {
                @Override
                public void handleMessage(WebSocketSession session, WebSocketMessage<?> message) throws Exception {
                    boolean closingBefore = ChatClosingState.closing(session);
                    super.handleMessage(session, message);
                    if (!session.getId().equals(heldSessionId) || !ChatClosingState.closing(session)) {
                        return;
                    }
                    if (closingBefore) {
                        requestAfterRejection.countDown();
                    } else {
                        openAfterRejection = session.isOpen();
                        errorRequested.countDown();
                    }
                }

                @Override
                public void afterConnectionEstablished(WebSocketSession session) throws Exception {
                    lastSessionId = session.getId();
                    super.afterConnectionEstablished(new WebSocketSessionDecorator(session) {
                        @Override
                        public void sendMessage(WebSocketMessage<?> message) throws IOException {
                            if (getId().equals(heldSessionId)) {
                                if (entered.getCount() > 0) { // 뒤의 프레임이 덮어쓰지 않는다
                                    firstHeld = new HeldWrite(String.valueOf(message.getPayload()), System.nanoTime());
                                }
                                entered.countDown();
                                awaitRelease(released);
                            }
                            super.sendMessage(message);
                        }
                    });
                }
            };
        }

        void hold(String sessionId) {
            entered = new CountDownLatch(1);
            released = new CountDownLatch(1);
            errorRequested = new CountDownLatch(1);
            requestAfterRejection = new CountDownLatch(1);
            heldSessionId = sessionId;
        }

        /** 서버가 거부를 처리해 ERROR 요청을 접수하고, 연결을 닫지 않은 채 앞 전송을 기다린다. */
        void awaitRejectedAndStillOpen() throws InterruptedException {
            assertThat(errorRequested.await(WAIT_SECONDS, TimeUnit.SECONDS)).as("ERROR 요청 접수").isTrue();
            assertThat(openAfterRejection).as("ERROR를 보내기 전 연결 유지").isTrue();
        }

        /** 종료가 정해진 뒤 그 연결이 보낸 요청을 서버가 받아 처리(버림)까지 마쳤다. */
        void awaitRequestAfterRejection() throws InterruptedException {
            assertThat(requestAfterRejection.await(WAIT_SECONDS, TimeUnit.SECONDS)).as("종료가 정해진 뒤의 요청 도착").isTrue();
        }

        HeldWrite awaitEntered() throws InterruptedException {
            assertThat(entered.await(WAIT_SECONDS, TimeUnit.SECONDS)).as("느린 연결의 쓰기 시작").isTrue();
            return firstHeld;
        }

        void release() {
            heldSessionId = null;
            released.countDown();
        }
    }

    private static void awaitRelease(CountDownLatch release) {
        try {
            release.await(HOLD_LIMIT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** 구독자에게 나간 MESSAGE를 처리한 스레드 이름. */
    private static final class HandledDeliveries implements ExecutorChannelInterceptor {
        final Queue<String> threads = new ConcurrentLinkedQueue<>();

        @Override
        public Message<?> beforeHandle(Message<?> message, MessageChannel channel, MessageHandler handler) {
            if (SimpMessageHeaderAccessor.getMessageType(message.getHeaders()) == SimpMessageType.MESSAGE) {
                threads.add(Thread.currentThread().getName());
            }
            return message;
        }

        List<String> byCaller() {
            return threads.stream().filter(name -> !name.startsWith(POOL_THREAD)).toList();
        }
    }

    private AbstractMessageChannel outbound() {
        return context.getBean("clientOutboundChannel", AbstractMessageChannel.class);
    }

    private ThreadPoolExecutor pool() {
        return ((ThreadPoolTaskExecutor) outboundExecutor).getThreadPoolExecutor();
    }

    /** 전송 스레드를 모두 멈춘다. 작은 대기열이 넘치지 않도록 하나씩 시작을 확인한다. */
    private void holdPool() throws InterruptedException {
        awaitUntil("앞선 전송 완료", () -> pool().getActiveCount() == 0 && backlog.pendingDeliveries() == 0);
        CountDownLatch release = new CountDownLatch(1);
        poolRelease = release;
        for (int i = 0; i < pool().getCorePoolSize(); i++) {
            CountDownLatch started = new CountDownLatch(1);
            outboundExecutor.execute(() -> {
                started.countDown();
                awaitRelease(release);
            });
            assertThat(started.await(WAIT_SECONDS, TimeUnit.SECONDS)).as("전송 스레드 점유").isTrue();
        }
        handled.threads.clear();
    }

    private void releasePool() {
        if (poolRelease != null) {
            poolRelease.countDown();
        }
    }

    /**
     * 빈 작업으로 대기열을 채운다. 작업은 막히지 않고, 가득 찬 실행기는 거부 예외를 던진다. 멈추지 않은 전송 스레드가 계속 꺼내 가도
     * 끝나도록 제한 시간을 둔다.
     */
    private void fillQueueTo(int size) {
        long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (backlog.pendingDeliveries() < size) {
            assertThat(System.nanoTime()).as("대기열 %d건 채우기", size).isLessThan(limit);
            outboundExecutor.execute(() -> { });
        }
    }

    private static void awaitUntil(String what, BooleanSupplier condition) throws InterruptedException {
        long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime()).as(what).isLessThan(limit);
            Thread.sleep(10);
        }
    }

    private static void assertBusy(CompletableFuture<ChatSendResult> result) {
        assertThatThrownBy(() -> result.get(WAIT_SECONDS, TimeUnit.SECONDS)).cause()
                .isInstanceOfSatisfying(ChatSendRejectedException.class,
                        rejected -> assertThat(rejected.code().code()).isEqualTo("CHAT_SEND_BUSY"));
    }

    private static long messageId(Frame frame) {
        return JsonPath.<Number>read(frame.body(), "$.data.messageId").longValue();
    }

    private int deleteMessage(String token, long broadcast, long messageId) throws Exception {
        String csrf = RawStompClient.issueCsrf(port);
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://localhost:" + port
                        + "/api/v1/broadcasts/" + broadcast + "/chats/" + messageId))
                .header("Cookie", "XSRF-TOKEN=" + csrf + "; " + AuthCookieNames.ACCESS_TOKEN + "=" + token)
                .header("X-XSRF-TOKEN", csrf).timeout(Duration.ofSeconds(WAIT_SECONDS)).DELETE().build(),
                HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    // ---- SEND 거부 ----

    @Test
    void newSendIsRejectedOnlyForSenderAndSucceedsAfterRecovery() throws Exception {
        long broadcast = f.liveBroadcast();
        RawStompClient sender = f.memberReady(f.accessToken(f.member("ov01")), broadcast);
        RawStompClient viewer = f.anonymousReady(broadcast);
        UUID key = UUID.randomUUID();
        holdPool();
        fillQueueTo(REJECT_THRESHOLD);
        CompletableFuture<ChatSendResult> rejected = nextSendResult(sends);

        send(sender, broadcast, body(key, "밀린 동안"));

        assertBusy(rejected);
        assertThat(f.messageCount(broadcast)).isZero();
        releasePool();
        assertPersonalError(sender, "CHAT_SEND_BUSY", key); // 연결은 유지된다
        assertNothing(viewer);

        send(sender, broadcast, body(key, "밀린 동안"));

        assertChatMessage(sender, broadcast, "밀린 동안");
        assertChatMessage(viewer, broadcast, "밀린 동안");
        assertThat(f.messageCount(broadcast)).isEqualTo(1);
    }

    @Test
    void retryOfStoredMessageIsRejectedButStoredRowStays() throws Exception { // CH-D063 (2)
        long broadcast = f.liveBroadcast();
        RawStompClient sender = f.memberReady(f.accessToken(f.member("ov02")), broadcast);
        UUID key = UUID.randomUUID();
        send(sender, broadcast, body(key, "이미 저장됨"));
        assertChatMessage(sender, broadcast, "이미 저장됨");
        List<Map<String, Object>> stored = jdbc.queryForList("SELECT * FROM chat_messages");
        holdPool();
        fillQueueTo(REJECT_THRESHOLD);
        CompletableFuture<ChatSendResult> rejected = nextSendResult(sends);

        send(sender, broadcast, body(key, "이미 저장됨"));

        assertBusy(rejected);
        releasePool();
        assertPersonalError(sender, "CHAT_SEND_BUSY", key);
        assertThat(jdbc.queryForList("SELECT * FROM chat_messages")).hasSize(1).isEqualTo(stored);

        CompletableFuture<ChatSendResult> retried = nextSendResult(sends);
        send(sender, broadcast, body(key, "이미 저장됨"));
        assertThat(retried.get(WAIT_SECONDS, TimeUnit.SECONDS)).isEqualTo(ChatSendResult.DUPLICATE);
        assertThat(jdbc.queryForList("SELECT * FROM chat_messages")).hasSize(1).isEqualTo(stored);
        assertNothing(sender);
    }

    // ---- 최종 대기열 상한 ----

    @Test
    void fullQueueMakesCallersDeliverDirectlyWithoutDroppingAnything() throws Exception {
        long broadcast = f.liveBroadcast();
        String token = f.accessToken(f.member("ov03"));
        RawStompClient sender = f.memberReady(token, broadcast);
        List<RawStompClient> viewers = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            viewers.add(f.anonymousReady(broadcast));
        }
        int subscribers = viewers.size() + 1;
        send(sender, broadcast, body(UUID.randomUUID(), "지울 메시지"));
        long deleted = messageId(assertChatMessage(sender, broadcast, "지울 메시지"));
        for (RawStompClient viewer : viewers) {
            assertChatMessage(viewer, broadcast, "지울 메시지");
        }
        holdPool();

        // 구독자 6명 가운데 4명분이 대기열을 채우고 나머지는 SEND를 처리하던 스레드가 직접 보낸다
        CompletableFuture<ChatSendResult> accepted = nextSendResult(sends);
        send(sender, broadcast, body(UUID.randomUUID(), "대기열을 채운다"));
        assertThat(accepted.get(WAIT_SECONDS, TimeUnit.SECONDS)).isEqualTo(ChatSendResult.SENT);
        assertThat(backlog.pendingDeliveries()).isEqualTo(QUEUE_CAPACITY);
        int direct = subscribers - QUEUE_CAPACITY;
        assertThat(handled.threads).hasSize(direct);

        // SEND 밖의 작업도 거부되지 않고 부른 스레드가 보낸다
        assertThat(transitions.interrupt(broadcast, f.activeSession(broadcast)))
                .isEqualTo(BroadcastTransitionResult.CHANGED);
        direct += subscribers;
        assertThat(handled.threads).hasSize(direct).contains(Thread.currentThread().getName());
        assertThat(deleteMessage(token, broadcast, deleted)).isEqualTo(204);
        direct += subscribers;
        assertThat(handled.threads).hasSize(direct);
        UUID busy = UUID.randomUUID();
        send(sender, broadcast, body(busy, "거부된다"));
        int withPersonalError = direct + 1;
        awaitUntil("개인 오류 직접 전송", () -> handled.threads.size() == withPersonalError);
        assertThat(handled.byCaller()).hasSize(withPersonalError); // 멈춘 전송 스레드가 처리한 것은 없다
        assertThat(backlog.pendingDeliveries()).isEqualTo(QUEUE_CAPACITY); // 상한을 넘지 않는다

        releasePool();

        for (RawStompClient viewer : viewers) {
            assertAllDelivered(receiveByType(viewer, 3), broadcast, deleted);
        }
        Map<String, Frame> mine = receiveByType(sender, 4);
        assertAllDelivered(mine, broadcast, deleted);
        assertPersonalError(mine.get(ChatSendFixtures.PERSONAL_ERROR), "CHAT_SEND_BUSY", busy);
        assertThat(handled.threads).hasSize(withPersonalError + QUEUE_CAPACITY);

        // 회복: 대기열이 비고 다시 전송 스레드가 보낸다
        awaitUntil("대기열 회복", () -> pool().getActiveCount() == 0 && backlog.pendingDeliveries() == 0);
        handled.threads.clear();
        send(sender, broadcast, body(UUID.randomUUID(), "방송 중이 아니다"));
        assertThat((String) JsonPath.read(sender.next().body(), "$.code")).isEqualTo("CHAT_BROADCAST_NOT_LIVE");
        assertThat(handled.byCaller()).isEmpty();
        assertThat(handled.threads).hasSize(1);
    }

    private void assertAllDelivered(Map<String, Frame> frames, long broadcast, long deleted) {
        assertChatMessage(frames.get(ChatSendFixtures.CHAT_MESSAGE), broadcast, "대기열을 채운다");
        assertStatusNotice(frames.get(ChatSendFixtures.STATUS_CHANGED), broadcast, "INTERRUPTED",
                f.broadcastTime("interrupted_at", broadcast));
        assertMessageDeleted(frames.get("MESSAGE_DELETED"), broadcast, deleted);
    }

    // ---- 느린 연결 ----

    @Test
    void slowConnectionIsClosedAloneAndRecoversMissedMessages() throws Exception {
        long broadcast = f.liveBroadcast();
        RawStompClient sender = f.memberReady(f.accessToken(f.member("ov04")), broadcast);
        RawStompClient healthy = f.anonymousReady(broadcast);
        RawStompClient slow = f.anonymousReady(broadcast);
        String slowSession = sessionHold.lastSessionId;
        send(sender, broadcast, body(UUID.randomUUID(), "처음"));
        long seen = messageId(assertChatMessage(sender, broadcast, "처음"));
        assertChatMessage(slow, broadcast, "처음");
        assertChatMessage(healthy, broadcast, "처음");

        sessionHold.hold(slowSession);
        String large = "가".repeat(300); // 본문만 900byte라 프레임 하나는 2,000byte보다 작고 둘을 합치면 크다
        List<Long> missed = new ArrayList<>();
        for (int i = 0; i < 3; i++) { // 첫째는 쓰는 중, 둘째는 버퍼, 셋째에서 한도를 넘는다
            send(sender, broadcast, body(UUID.randomUUID(), large));
            missed.add(messageId(assertChatMessage(sender, broadcast, large)));
            assertChatMessage(healthy, broadcast, large);
            if (i == 0) {
                sessionHold.awaitEntered();
            } else if (i == 1) {
                awaitUntil("둘째 메시지의 버퍼 저장", () -> pool().getActiveCount() == 1);
                assertThat(slow.isClosed()).isFalse();
            }
        }

        assertThat(slow.awaitClose()).isEqualTo(CloseStatus.SESSION_NOT_RELIABLE.getCode());
        sessionHold.release();
        assertThat(slow.poll(Duration.ZERO)).isNull();
        assertThat(sender.isClosed()).isFalse();
        assertThat(healthy.isClosed()).isFalse();

        RawStompClient reconnected = f.anonymousConnected();
        reconnected.subscribeWithReceipt("s", "/topic/chat/" + broadcast, "again");
        assertReceipt(reconnected, "again");
        assertThat(messageIds(ChatSendFixtures.history(port, broadcast, "?after=" + seen, null)))
                .containsExactlyElementsOf(missed);
        send(sender, broadcast, body(UUID.randomUUID(), "복구 뒤"));
        assertChatMessage(reconnected, broadcast, "복구 뒤");
        assertChatMessage(healthy, broadcast, "복구 뒤");
    }

    // ---- ERROR를 보낸 뒤 종료(CH-T054) ----

    @Test
    void errorIsSentAfterThePrecedingFrameAndOnlyThenTheConnectionIsClosed() throws Exception {
        long broadcast = f.liveBroadcast();
        RawStompClient sender = f.memberReady(f.accessToken(f.member("ov05")), broadcast);
        RawStompClient rejected = f.memberReady(f.accessToken(f.member("ov06")), broadcast);
        sessionHold.hold(sessionHold.lastSessionId);
        send(sender, broadcast, body(UUID.randomUUID(), "앞 전송"));
        assertChatMessage(sender, broadcast, "앞 전송");
        sessionHold.awaitEntered();
        long stored = f.totalMessages();

        rejected.subscribe("over", "/topic/unknown"); // 거부된다. ERROR는 앞 전송이 끝나야 보낼 수 있다
        sessionHold.awaitRejectedAndStillOpen();
        send(rejected, broadcast, body(UUID.randomUUID(), "종료가 정해진 뒤의 요청"));
        sessionHold.awaitRequestAfterRejection();
        send(sender, broadcast, body(UUID.randomUUID(), "종료가 정해진 뒤의 메시지"));
        assertChatMessage(sender, broadcast, "종료가 정해진 뒤의 메시지"); // 다른 연결에는 영향이 없다
        sessionHold.release();

        assertChatMessage(rejected, broadcast, "앞 전송");
        ChatSendFixtures.assertErrorAndClosed(rejected, "AUTH_ACCESS_DENIED");
        assertThat(rejected.poll(Duration.ZERO)).isNull();
        assertThat(f.totalMessages()).isEqualTo(stored + 1);
    }

    @Test
    void connectionIsClosedWithoutTheErrorWhenThePrecedingFrameStaysBlocked() throws Exception {
        long broadcast = f.liveBroadcast();
        RawStompClient sender = f.memberReady(f.accessToken(f.member("ov07")), broadcast);
        RawStompClient rejected = f.anonymousReady(broadcast);
        sessionHold.hold(sessionHold.lastSessionId);
        send(sender, broadcast, body(UUID.randomUUID(), "막힌 전송"));
        SessionHold.HeldWrite blocked = sessionHold.awaitEntered();
        assertThat(blocked.frame()).as("멈춘 프레임").contains("막힌 전송");
        Thread.sleep(2_000); // 마감은 ERROR 요청이 아니라 앞 전송의 쓰기 시작부터 잰다

        rejected.subscribe("over", "/topic/unknown");

        awaitUntil("마감 뒤 종료", rejected::isClosed);
        assertThat(Duration.ofNanos(System.nanoTime() - blocked.startedNanos()))
                .isBetween(Duration.ofMillis(9_900), Duration.ofMillis(11_500));
        assertThat(rejected.awaitClose()).isEqualTo(CloseStatus.SESSION_NOT_RELIABLE.getCode());
        assertThat(rejected.poll(Duration.ZERO)).isNull();
    }

    // ---- 실행기 ----

    @Test
    void chatKeepsItsOwnBoundedExecutorEvenWhenSharedExecutorExists() {
        assertThat(outboundExecutor).isNotSameAs(context.getBean("applicationTaskExecutor"));
        assertThat(pool().getQueue().remainingCapacity()).isEqualTo(QUEUE_CAPACITY);
        assertThat(pool().getMaximumPoolSize()).isEqualTo(pool().getCorePoolSize())
                .isEqualTo(2 * Runtime.getRuntime().availableProcessors());
    }

    @Test
    void sessionLimitsReachTheWebSocketHandler() { // CH-D064 (1)
        SubProtocolWebSocketHandler handler = (SubProtocolWebSocketHandler) WebSocketHandlerDecorator.unwrap(
                context.getBean("subProtocolWebSocketHandler", WebSocketHandler.class));

        assertThat(handler.getSendBufferSizeLimit()).isEqualTo(2_000);
        assertThat(handler.getSendTimeLimit()).isEqualTo(10_000);
    }
}
