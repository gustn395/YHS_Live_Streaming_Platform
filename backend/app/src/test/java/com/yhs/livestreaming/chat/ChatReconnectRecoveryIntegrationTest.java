package com.yhs.livestreaming.chat;

import static com.yhs.livestreaming.chat.ChatSendFixtures.assertChatMessage;
import static com.yhs.livestreaming.chat.ChatSendFixtures.assertErrorAndClosed;
import static com.yhs.livestreaming.chat.ChatSendFixtures.assertNothing;
import static com.yhs.livestreaming.chat.ChatSendFixtures.assertReceipt;
import static com.yhs.livestreaming.chat.ChatSendFixtures.body;
import static com.yhs.livestreaming.chat.ChatSendFixtures.messageIds;
import static com.yhs.livestreaming.chat.ChatSendFixtures.nextSendResult;
import static com.yhs.livestreaming.chat.ChatSendFixtures.send;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;

import com.jayway.jsonpath.JsonPath;
import com.yhs.livestreaming.chat.app.ChatSendResult;
import com.yhs.livestreaming.chat.app.ChatSendService;
import com.yhs.livestreaming.global.security.jwt.AccessTokenIssuer;
import com.yhs.livestreaming.member.app.api.MemberQueryApi;
import com.yhs.livestreaming.member.app.session.LoginSessionStore;
import java.lang.ref.WeakReference;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageHandler;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.broker.SimpleBrokerMessageHandler;
import org.springframework.messaging.simp.broker.SubscriptionRegistry;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.AbstractMessageChannel;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.ExecutorChannelInterceptor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.util.MultiValueMap;
import testsupport.AppIntegrationTest;
import testsupport.RawStompClient;
import testsupport.RawStompClient.Frame;

/**
 * 재연결·누락 복구의 서버 계약(CH-D040~CH-D043). 구독 등록 확인 RECEIPT(CH-T036)와 {@code after} 조회로 단절·전파 실패·조회와 구독 사이
 * 경쟁에서 생긴 빈 구간을 되찾는지(CH-T025) 실제 WebSocket·PostgreSQL로 본다. 화면 쪽 병합은 CH-FE-04가 검증한다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AppIntegrationTest
class ChatReconnectRecoveryIntegrationTest {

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

    @MockitoSpyBean
    private MemberQueryApi members;

    @MockitoSpyBean
    private ChatSendService sends;

    private ChatSendFixtures f;
    private final ReceiptRecorder sentReceipts = new ReceiptRecorder();

    @BeforeEach
    void setUp() {
        f = new ChatSendFixtures(port, jdbc, issuer, sessions, context);
        outbound().addInterceptor(sentReceipts);
    }

    @AfterEach
    void cleanUp() {
        outbound().removeInterceptor(sentReceipts);
        reset(members, sends);
        f.cleanUp();
        redis.delete(redis.keys("auth:*"));
    }

    // ---- 도구 ----

    private record SentReceipt(String sessionId, String receiptId) {
    }

    /** 서버가 클라이언트 쪽 채널에 내보낸 RECEIPT를 모두 기록한다(클라이언트 도착 여부와 관계없이). */
    private static final class ReceiptRecorder implements ChannelInterceptor {
        final Queue<SentReceipt> sent = new ConcurrentLinkedQueue<>();

        @Override
        public Message<?> preSend(Message<?> message, MessageChannel channel) {
            StompHeaderAccessor accessor = StompHeaderAccessor.wrap(message);
            if (accessor.getCommand() == StompCommand.RECEIPT) {
                sent.add(new SentReceipt(accessor.getSessionId(), accessor.getReceiptId()));
            }
            return message;
        }
    }

    /** {@code heldReceipt}를 실은 구독의 등록을 {@link #release}까지 멈추는 registry 위임 래퍼. 나머지는 그대로 넘긴다. */
    private static final class HoldingRegistry implements SubscriptionRegistry {
        private final SubscriptionRegistry delegate;
        private final String heldReceipt;
        private final CountDownLatch reached = new CountDownLatch(1);
        private final CountDownLatch released = new CountDownLatch(1);

        HoldingRegistry(SubscriptionRegistry delegate, String heldReceipt) {
            this.delegate = delegate;
            this.heldReceipt = heldReceipt;
        }

        void awaitReached() {
            await(reached);
        }

        void release() {
            released.countDown();
        }

        @Override
        public void registerSubscription(Message<?> subscribeMessage) {
            if (heldReceipt.equals(StompHeaderAccessor.wrap(subscribeMessage).getReceipt())) {
                reached.countDown();
                await(released);
            }
            delegate.registerSubscription(subscribeMessage);
        }

        @Override
        public void unregisterSubscription(Message<?> unsubscribeMessage) {
            delegate.unregisterSubscription(unsubscribeMessage);
        }

        @Override
        public void unregisterAllSubscriptions(String sessionId) {
            delegate.unregisterAllSubscriptions(sessionId);
        }

        @Override
        public MultiValueMap<String, String> findSubscriptions(Message<?> message) {
            return delegate.findSubscriptions(message);
        }

        private static void await(CountDownLatch latch) {
            try {
                if (!latch.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("대기 제한 시간 초과");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
    }

    private interface HeldScenario {
        void run(HoldingRegistry held) throws Exception;
    }

    /** 그 구독의 등록만 멈춘 상태로 실행하고, 실패해도 멈춤을 풀고 원래 registry로 되돌린다. 운영 스레드·순서 설정은 그대로다. */
    private void holdingRegistration(String receipt, HeldScenario scenario) throws Exception {
        SimpleBrokerMessageHandler broker = broker();
        SubscriptionRegistry original = broker.getSubscriptionRegistry();
        HoldingRegistry held = new HoldingRegistry(original, receipt);
        broker.setSubscriptionRegistry(held);
        try {
            scenario.run(held);
        } finally {
            held.release();
            broker.setSubscriptionRegistry(original);
        }
    }

    private AbstractMessageChannel outbound() {
        return context.getBean("clientOutboundChannel", AbstractMessageChannel.class);
    }

    private SimpleBrokerMessageHandler broker() {
        return context.getBean(SimpleBrokerMessageHandler.class);
    }

    private Set<String> subscribedSessions(long broadcastId) {
        SimpMessageHeaderAccessor probe = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
        probe.setDestination(topic(broadcastId));
        return broker().getSubscriptionRegistry()
                .findSubscriptions(MessageBuilder.createMessage(new byte[0], probe.getMessageHeaders())).keySet();
    }

    private static String topic(long broadcastId) {
        return "/topic/chat/" + broadcastId;
    }

    private List<String> sentReceiptIds() {
        return sentReceipts.sent.stream().map(SentReceipt::receiptId).toList();
    }

    private List<Long> after(long broadcastId, long afterMessageId) throws Exception {
        return messageIds(ChatSendFixtures.history(port, broadcastId, "?after=" + afterMessageId, null));
    }

    /** 보내고, 보낸 사람이 받은 전파에서 messageId를 얻는다. */
    private static long sendAndReceive(RawStompClient sender, long broadcastId, String content) {
        send(sender, broadcastId, body(UUID.randomUUID(), content));
        return messageId(assertChatMessage(sender, broadcastId, content));
    }

    private static long messageId(Frame frame) {
        return JsonPath.<Number>read(frame.body(), "$.data.messageId").longValue();
    }

    // ---- 구독 등록 확인 (CH-D041, CH-T036) ----

    @Test
    void receiptGoesOnceToRequestingSessionOnly() throws Exception {
        long broadcast = f.liveBroadcast();
        String token = f.accessToken(f.member("rc01"));
        RawStompClient me = f.memberConnected(token);
        RawStompClient myOtherConnection = f.memberConnected(token);
        RawStompClient stranger = f.anonymousConnected();

        me.subscribeWithReceipt("s-1", topic(broadcast), "sub\\c1"); // "sub:1"을 STOMP 1.2로 이스케이프한 값

        assertReceipt(me, "sub\\c1");
        assertNothing(me);
        assertNothing(myOtherConnection);
        assertNothing(stranger);
        assertThat(subscribedSessions(broadcast)).hasSize(1);
        assertThat(sentReceipts.sent)
                .containsExactly(new SentReceipt(subscribedSessions(broadcast).iterator().next(), "sub:1"));
    }

    @Test
    void receiptIsNotPublishedWhileRegistrationIsDelayed() throws Exception {
        long broadcast = f.liveBroadcast();
        long other = f.liveBroadcast();
        RawStompClient client = f.anonymousConnected();

        holdingRegistration("slow", held -> {
            client.subscribeWithReceipt("s-1", topic(broadcast), "slow");
            held.awaitReached();
            client.subscribeWithReceipt("s-2", topic(other), "fast"); // 같은 연결의 뒤 구독은 먼저 끝난다

            assertReceipt(client, "fast");
            assertThat(sentReceiptIds()).containsExactly("fast"); // 서버도 내보내지 않았다
            assertThat(subscribedSessions(broadcast)).isEmpty();

            held.release();
            assertReceipt(client, "slow");
            assertThat(sentReceiptIds()).containsExactly("fast", "slow");
        });
    }

    @Test
    void rejectedSubscriptionGetsErrorWithoutReceipt() throws Exception {
        long deleted = f.broadcast("ENDED", true);
        RawStompClient client = f.anonymousConnected();

        client.subscribeWithReceipt("s-1", topic(deleted), "r-1");

        assertErrorAndClosed(client, "AUTH_ACCESS_DENIED"); // CH-D017
        assertThat(sentReceipts.sent).isEmpty();
    }

    @Test
    void personalErrorQueueSubscriptionGetsNoReceipt() throws Exception { // 지원 범위는 채팅 Topic뿐이다
        long broadcast = f.liveBroadcast();
        RawStompClient me = f.memberConnected(f.accessToken(f.member("rc02")));

        me.subscribeWithReceipt("e", ChatSendFixtures.ERRORS, "errors");
        me.subscribeWithReceipt("t", topic(broadcast), "topic");

        assertReceipt(me, "topic");
        assertNothing(me);
        assertThat(sentReceiptIds()).containsExactly("topic");
    }

    /** 연결이 어떻게 끝나든, 끝난 뒤에 늦게 처리된 구독이 있든 그 연결의 세션 속성(구독 ID 사용 이력 포함)은 남지 않는다. */
    @ParameterizedTest
    @EnumSource(Ending.class)
    void subscriptionIdHistoryDisappearsWithConnection(Ending ending) throws Exception {
        long broadcast = f.liveBroadcast();
        SessionProbe probe = new SessionProbe();
        AbstractMessageChannel inbound = context.getBean("clientInboundChannel", AbstractMessageChannel.class);
        inbound.addInterceptor(probe);
        try {
            RawStompClient client = f.anonymousConnected();
            client.subscribeWithReceipt("s-1", topic(broadcast), "r-1");
            assertReceipt(client, "r-1");
            switch (ending) {
                case DISCONNECT -> client.send("DISCONNECT", Map.of(), null);
                case ABORT -> client.abort();
                case ABORT_WHILE_REGISTERING -> holdingRegistration("late", held -> {
                    client.subscribeWithReceipt("s-2", topic(broadcast), "late");
                    held.awaitReached();
                    client.abort();
                    probe.awaitSessionEnd(); // 브로커가 종료를 처리한 뒤에 등록이 이어진다
                    held.release();
                });
            }
            if (ending == Ending.DISCONNECT) {
                client.awaitClose();
            }
            probe.awaitSessionEnd();

            assertThat(probe.attributesCollected()).as("세션 속성 회수").isTrue();
        } finally {
            inbound.removeInterceptor(probe);
            // 종료 뒤 등록된 구독은 Spring registry에 남는다(기존 브로커 동작). 다른 테스트에 남기지 않는다
            if (probe.sessionId != null) {
                broker().getSubscriptionRegistry().unregisterAllSubscriptions(probe.sessionId);
            }
        }
    }

    private enum Ending { DISCONNECT, ABORT, ABORT_WHILE_REGISTERING }

    /** 구독한 연결의 세션 속성을 약한 참조로만 잡고, 브로커가 그 연결의 DISCONNECT 처리를 마쳤는지 본다. */
    private static final class SessionProbe implements ExecutorChannelInterceptor {
        private final CountDownLatch ended = new CountDownLatch(1);
        private volatile WeakReference<Map<String, Object>> attributes;
        private volatile String sessionId;

        @Override
        public Message<?> preSend(Message<?> message, MessageChannel channel) {
            SimpMessageType type = SimpMessageHeaderAccessor.getMessageType(message.getHeaders());
            if (type == SimpMessageType.SUBSCRIBE && attributes == null) {
                sessionId = SimpMessageHeaderAccessor.getSessionId(message.getHeaders());
                attributes = new WeakReference<>(SimpMessageHeaderAccessor.getSessionAttributes(message.getHeaders()));
            }
            return message;
        }

        @Override
        public void afterMessageHandled(Message<?> message, MessageChannel channel, MessageHandler handler, Exception ex) {
            // 채널에 넣은 때가 아니라 브로커 작업이 끝난 때다
            if (handler instanceof SimpleBrokerMessageHandler && SimpMessageHeaderAccessor.getMessageType(message.getHeaders()) == SimpMessageType.DISCONNECT
                    && SimpMessageHeaderAccessor.getSessionId(message.getHeaders()).equals(sessionId)) {
                ended.countDown();
            }
        }

        void awaitSessionEnd() throws InterruptedException {
            assertThat(ended.await(10, TimeUnit.SECONDS)).as("연결 종료 처리").isTrue();
        }

        boolean attributesCollected() throws InterruptedException {
            for (int i = 0; i < 100 && attributes.get() != null; i++) {
                System.gc();
                Thread.sleep(100);
            }
            return attributes.get() == null;
        }
    }

    // ---- 누락 복구 (CH-D040·CH-D042, CH-T025) ----

    @Test
    void messagesSavedAndDeletedWhileDisconnectedAreReconciled() throws Exception {
        long broadcast = f.liveBroadcast();
        RawStompClient sender = f.memberReady(f.accessToken(f.member("rc03")), broadcast);
        RawStompClient viewer = f.anonymousReady(broadcast);
        long deletedLater = sendAndReceive(sender, broadcast, "첫 메시지");
        long kept = sendAndReceive(sender, broadcast, "둘째 메시지");
        assertChatMessage(viewer, broadcast, "첫 메시지");
        assertChatMessage(viewer, broadcast, "둘째 메시지");

        viewer.abort();
        long missed = sendAndReceive(sender, broadcast, "끊긴 동안");
        jdbc.update("UPDATE chat_messages SET deleted_at = now() WHERE id = ?", deletedLater);

        RawStompClient reconnected = f.anonymousConnected();
        reconnected.subscribeWithReceipt("s-1", topic(broadcast), "r-1");
        assertReceipt(reconnected, "r-1");

        // 화면 최고령 ID부터 대조하므로 빠진 메시지가 나오고 지워진 메시지는 없다
        assertThat(after(broadcast, deletedLater - 1)).containsExactly(kept, missed);
    }

    @Test
    void messageWhosePropagationFailedIsFoundByAfterQuery() throws Exception {
        long broadcast = f.liveBroadcast();
        RawStompClient sender = f.memberReady(f.accessToken(f.member("rc04")), broadcast);
        long first = sendAndReceive(sender, broadcast, "전파됨");
        AtomicInteger failedLookups = new AtomicInteger();
        doAnswer(call -> {
            failedLookups.incrementAndGet();
            throw new IllegalStateException("member lookup failed");
        }).when(members).findById(anyLong());
        CompletableFuture<ChatSendResult> handled = nextSendResult(sends);
        try {
            send(sender, broadcast, body(UUID.randomUUID(), "전파 실패"));
            // 저장은 성공이다(CH-D024). 처리가 끝나기 전에 무수신을 보거나 spy를 되돌리면 이 메시지가 뒤늦게 전파될 수 있다
            assertThat(handled.get(10, TimeUnit.SECONDS)).isEqualTo(ChatSendResult.SENT);
            assertThat(failedLookups).hasValue(1);
            assertNothing(sender);
        } finally {
            reset(members, sends);
        }
        long last = sendAndReceive(sender, broadcast, "다시 전파됨");

        long lost = jdbc.queryForObject("SELECT id FROM chat_messages WHERE content = '전파 실패'", Long.class);
        // 마지막 수신 ID부터 보면 놓친다. 화면 최고령 ID부터 대조해야 나온다(CH-D042)
        assertThat(after(broadcast, last)).isEmpty();
        assertThat(after(broadcast, first - 1)).containsExactly(first, lost, last);
    }

    @Test
    void queryAfterReceiptCoversMessageSavedBeforeRegistration() throws Exception {
        long broadcast = f.liveBroadcast();
        RawStompClient sender = f.memberReady(f.accessToken(f.member("rc05")), broadcast);
        RawStompClient viewer = f.anonymousConnected();

        holdingRegistration("r-1", held -> {
            viewer.subscribeWithReceipt("s-1", topic(broadcast), "r-1");
            held.awaitReached();
            long duringRegistration = sendAndReceive(sender, broadcast, "등록 전 저장"); // 이 연결에는 전파되지 않는다
            held.release();

            assertReceipt(viewer, "r-1");
            assertThat(after(broadcast, 0)).containsExactly(duringRegistration);

            long afterReceipt = sendAndReceive(sender, broadcast, "확인 뒤 저장");
            // 확인 뒤 저장된 메시지는 실시간으로 온다. 다음 프레임이 이것이므로 등록 전 메시지는 오지 않았다
            assertThat(messageId(assertChatMessage(viewer, broadcast, "확인 뒤 저장"))).isEqualTo(afterReceipt);
            assertThat(after(broadcast, 0)).containsExactly(duringRegistration, afterReceipt);
        });
    }
}
