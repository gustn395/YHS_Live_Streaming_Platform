package com.yhs.livestreaming.chat.in.websocket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessagingException;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.broker.SimpleBrokerMessageHandler;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ExecutorSubscribableChannel;
import org.springframework.messaging.support.MessageBuilder;

/**
 * 구독 등록 확인(CH-D041, CH-T036). 실제 Simple Broker와 구독 registry를 인바운드 채널에 붙이고, 채널이 처리 뒤 부르는 콜백으로
 * RECEIPT가 나가는지 본다. 채널에 실행기가 없으므로 모든 처리는 같은 스레드에서 끝난다.
 */
class ChatSubscriptionReceiptInterceptorTest {

    private static final String TOPIC = "/topic/chat/10";

    private final ExecutorSubscribableChannel inbound = new ExecutorSubscribableChannel();
    private final ExecutorSubscribableChannel outbound = new ExecutorSubscribableChannel();
    private final List<StompHeaderAccessor> receipts = new CopyOnWriteArrayList<>();
    private final TestRegistry registry = new TestRegistry();
    private final ChatSubscriptionReceiptInterceptor interceptor = new ChatSubscriptionReceiptInterceptor(registry);
    /** WebSocket 세션마다 하나인 세션 속성(실제 인바운드 메시지에 늘 실려 온다). */
    private final Map<String, Map<String, Object>> attributes = new HashMap<>();
    private final SimpleBrokerMessageHandler broker = new SimpleBrokerMessageHandler(inbound, outbound,
            new ExecutorSubscribableChannel(), List.of("/topic", "/queue"));

    @BeforeEach
    void setUp() {
        inbound.addInterceptor(interceptor);
        outbound.subscribe(message -> {
            StompHeaderAccessor accessor = StompHeaderAccessor.wrap(message);
            if (accessor.getCommand() == StompCommand.RECEIPT) {
                receipts.add(accessor);
            }
        });
        broker.setSubscriptionRegistry(registry);
    }

    /** 등록 판정 횟수를 세고, 등록을 실패시키거나 조용히 무시할 수 있는 실제 registry(CH-D066 등록 기록 포함). */
    private static final class TestRegistry extends RecordedSubscriptionRegistry {
        int lookups;
        boolean failRegistration;
        boolean failAfterRegistration;
        /** 세션마다 실제로 등록된(가장 먼저 등록한) Destination. */
        final Map<String, String> registeredDestination = new ConcurrentHashMap<>();
        String ignoredSession;
        /** 등록 판정 결과를 만든 뒤, 돌려주기 직전에 한 번 실행한다. */
        Runnable afterLookup = () -> { };

        @Override
        protected synchronized void addSubscriptionInternal(String sessionId, String subscriptionId, String destination,
                                               Message<?> message) {
            if (failRegistration) {
                throw new IllegalStateException("registration failed");
            }
            if (!sessionId.equals(ignoredSession)) {
                registeredDestination.putIfAbsent(sessionId, destination);
                super.addSubscriptionInternal(sessionId, subscriptionId, destination, message);
            }
            if (failAfterRegistration) {
                throw new IllegalStateException("failed after registration");
            }
        }

        @Override
        boolean registered(String sessionId, String subscriptionId, String destination) {
            lookups++;
            boolean found = super.registered(sessionId, subscriptionId, destination);
            Runnable hook = afterLookup;
            afterLookup = () -> { };
            hook.run();
            return found;
        }
    }

    private Message<byte[]> frame(StompCommand command, String session, String id, String destination,
                                         String receipt) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(command);
        accessor.setSessionId(session);
        accessor.setSessionAttributes(attributes.computeIfAbsent(session, s -> new ConcurrentHashMap<>()));
        accessor.setSubscriptionId(id);
        accessor.setDestination(destination);
        if (receipt != null) {
            accessor.setReceipt(receipt);
        }
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    private void subscribe(String session, String id, String destination, String receipt) {
        inbound.send(frame(StompCommand.SUBSCRIBE, session, id, destination, receipt));
    }

    /**
     * 그 Destination의 registry 캐시를 만든다(실제로는 메시지가 한 번 전파되면 생긴다). 캐시가 있으면 registry는 이미 쓰는 구독 ID의 새
     * 구독을 등록하지 않으면서도 조회 결과에는 넣는다.
     */
    private void cacheDestination(String destination) {
        registry.findSubscriptions(frame(StompCommand.MESSAGE, "server", "none", destination, null));
    }

    private List<String> receiptIds() {
        return receipts.stream().map(StompHeaderAccessor::getReceiptId).toList();
    }

    @Test
    void registeredSubscriptionGetsOneReceiptForItsSession() {
        broker.start();

        subscribe("A", "s-1", TOPIC, "r-1");

        assertThat(receiptIds()).containsExactly("r-1");
        assertThat(receipts.get(0).getSessionId()).isEqualTo("A");
    }

    @Test
    void subscriptionWithoutReceiptHeaderDoesNotTouchRegistry() {
        broker.start();

        subscribe("A", "s-1", TOPIC, null);

        assertThat(receipts).isEmpty();
        assertThat(registry.lookups).isZero();
    }

    @Test
    void brokerThatIsNotRunningIgnoresFrameSoNoReceipt() {
        inbound.subscribe(broker); // 시작하지 않은 브로커는 예외 없이 프레임을 무시한다

        subscribe("A", "s-1", TOPIC, "r-1");

        assertThat(receipts).isEmpty();
    }

    @Test
    void failedRegistrationGetsNoReceipt() {
        broker.start();
        registry.failRegistration = true;

        assertThatThrownBy(() -> subscribe("A", "s-1", TOPIC, "r-1")).isInstanceOf(MessagingException.class);

        assertThat(receipts).isEmpty();
    }

    @Test
    void failureAfterRegistrationGetsNoReceipt() { // 등록됐어도 브로커 처리가 예외로 끝나면 확인하지 않는다
        broker.start();
        registry.failAfterRegistration = true;

        assertThatThrownBy(() -> subscribe("A", "s-1", TOPIC, "r-1")).isInstanceOf(MessagingException.class);

        assertThat(receipts).isEmpty();
    }

    @Test
    void sameSubscriptionIdOfAnotherSessionDoesNotConfirm() {
        broker.start();
        subscribe("B", "s-1", TOPIC, null);
        registry.ignoredSession = "A";

        subscribe("A", "s-1", TOPIC, "r-1");

        assertThat(receipts).isEmpty();
    }

    @Test
    void reusedSubscriptionIdForAnotherDestinationIsNotConfirmed() { // 브로커는 먼저 등록된 구독을 유지한다
        broker.start();
        cacheDestination(TOPIC);
        cacheDestination("/topic/chat/11");
        subscribe("A", "s-1", TOPIC, "r-1");

        subscribe("A", "s-1", "/topic/chat/11", "r-2");

        assertThat(receiptIds()).containsExactly("r-1");
    }

    @Test
    void reusedIdIsNotConfirmedEvenWhenItsFrameStartedFirst() { // 두 프레임이 다른 스레드에서 엇갈려 처리되는 경우
        broker.start();
        cacheDestination(TOPIC);
        cacheDestination("/topic/chat/11");
        Message<byte[]> startedFirst = frame(StompCommand.SUBSCRIBE, "A", "s-1", "/topic/chat/11", "late");

        interceptor.preSend(startedFirst, inbound);
        subscribe("A", "s-1", TOPIC, null); // 먼저 등록된다
        broker.handleMessage(startedFirst);
        interceptor.afterMessageHandled(startedFirst, inbound, broker, null);

        assertThat(receipts).isEmpty();
    }

    /** 개인 오류 큐는 다른 처리기가 브로커에 등록한다. 그 등록이 앞서고, 받은 프레임 자체의 브로커 작업이 늦어져도 재사용을 안다. */
    @Test
    void idRegisteredThroughUserDestinationIsKnownAsUsedBeforeItsOwnBrokerTask() {
        cacheDestination(TOPIC);
        inbound.subscribe(message -> { // 브로커보다 먼저 도는 UserDestinationMessageHandler 역할
            if ("/user/queue/errors".equals(SimpMessageHeaderAccessor.getDestination(message.getHeaders()))) {
                broker.handleMessage(frame(StompCommand.SUBSCRIBE, "A", "s-1", "/queue/errors-userA", null));
                subscribe("A", "s-1", TOPIC, "r-1");
            }
        });
        broker.start();

        subscribe("A", "s-1", "/user/queue/errors", null);

        assertThat(registry.registeredDestination).containsEntry("A", "/queue/errors-userA");
        assertThat(receipts).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {TOPIC, "/topic/chat/11"})
    void usedSubscriptionIdIsNeverConfirmedAgainEvenAfterUnsubscribe(String destination) {
        // 늦게 처리된 UNSUBSCRIBE가 새 구독을 지울 수 있어, 해제한 ID도 다시 확인하지 않는다
        broker.start();
        subscribe("A", "s-1", TOPIC, "r-1");
        inbound.send(frame(StompCommand.UNSUBSCRIBE, "A", "s-1", null, null));

        subscribe("A", "s-1", destination, "r-2");
        subscribe("A", "s-2", destination, "r-3"); // 새 ID는 확인한다

        assertThat(receiptIds()).containsExactly("r-1", "r-3");
    }

    @ParameterizedTest
    @ValueSource(strings = {TOPIC, "/topic/chat/11", "/user/queue/errors"})
    void idFirstUsedWithoutReceiptCountsAsUsed(String destination) {
        broker.start();
        subscribe("A", "s-1", destination, null);

        subscribe("A", "s-1", TOPIC, "r-1");

        assertThat(receipts).isEmpty();
    }

    @Test
    void usedIdsAreTrackedPerSession() {
        broker.start();
        subscribe("A", "s-1", TOPIC, "r-1");

        subscribe("B", "s-1", TOPIC, "r-2");

        assertThat(receiptIds()).containsExactly("r-1", "r-2");
        assertThat(receipts.get(1).getSessionId()).isEqualTo("B");
    }

    /** 같은 ID의 SUBSCRIBE 여러 개가 동시에 처리돼도, 나간 확인은 많아야 하나이고 실제로 등록된 구독의 것이다. */
    @Test
    void concurrentUseOfSameIdNeverConfirmsUnregisteredSubscription() throws Exception {
        broker.start();
        int threads = 4;
        for (int i = 0; i < threads; i++) {
            cacheDestination("/topic/chat/" + (20 + i));
        }
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            for (int round = 0; round < 500; round++) {
                String session = "S" + round;
                receipts.clear();
                CyclicBarrier start = new CyclicBarrier(threads);
                List<Future<?>> sent = new ArrayList<>();
                for (int i = 0; i < threads; i++) {
                    String destination = "/topic/chat/" + (20 + i);
                    Message<byte[]> subscribe = frame(StompCommand.SUBSCRIBE, session, "s-1", destination, destination);
                    sent.add(pool.submit(() -> {
                        start.await(10, TimeUnit.SECONDS);
                        return inbound.send(subscribe);
                    }));
                }
                for (Future<?> one : sent) {
                    one.get(10, TimeUnit.SECONDS);
                }
                assertThat(receiptIds()).hasSizeLessThanOrEqualTo(1)
                        .allMatch(registry.registeredDestination.get(session)::equals);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    // ---- 해제·연결 종료와 RECEIPT 판정의 경쟁 (CH-D066 (4), CH-T053 (4))

    /** 등록 확인 전에 처리된 해제: 판정 시점에 등록돼 있지 않으므로 보내지 않는다. */
    @Test
    void unsubscribeProcessedBeforeTheCheckGetsNoReceipt() {
        broker.start();
        Message<byte[]> subscribe = frame(StompCommand.SUBSCRIBE, "A", "s-1", TOPIC, "r-1");
        interceptor.preSend(subscribe, inbound);
        broker.handleMessage(subscribe);

        inbound.send(frame(StompCommand.UNSUBSCRIBE, "A", "s-1", null, null));
        interceptor.afterMessageHandled(subscribe, inbound, broker, null);

        assertThat(receipts).isEmpty();
    }

    /** 등록 확인 전에 처리된 연결 종료도 같다. */
    @Test
    void sessionEndProcessedBeforeTheCheckGetsNoReceipt() {
        broker.start();
        Message<byte[]> subscribe = frame(StompCommand.SUBSCRIBE, "A", "s-1", TOPIC, "r-1");
        interceptor.preSend(subscribe, inbound);
        broker.handleMessage(subscribe);

        broker.handleMessage(frame(StompCommand.DISCONNECT, "A", null, null, null));
        interceptor.afterMessageHandled(subscribe, inbound, broker, null);

        assertThat(receipts).isEmpty();
    }

    /**
     * 등록 확인 뒤, RECEIPT 발행 전에 처리된 해제: 판정 시점에는 등록돼 있었으므로 RECEIPT가 나간다. 확인과 발행 사이를 잠그지 않아서 남는
     * 경쟁이고, 보장 범위는 "판정 시점에 등록돼 있던 구독에만 보낸다"까지다(stomp-protocol RECEIPT 절).
     */
    @Test
    void unsubscribeAfterTheCheckDoesNotStopTheReceipt() {
        broker.start();
        registry.afterLookup = () -> inbound.send(frame(StompCommand.UNSUBSCRIBE, "A", "s-1", null, null));

        subscribe("A", "s-1", TOPIC, "r-1");

        assertThat(receiptIds()).containsExactly("r-1");
        assertThat(registry.registered("A", "s-1", TOPIC)).isFalse();
    }

    /** 등록 확인 뒤, 발행 전에 처리된 연결 종료도 같다. 끝난 세션으로 가는 RECEIPT는 전송 단계에서 버려진다. */
    @Test
    void sessionEndAfterTheCheckDoesNotStopTheReceipt() {
        broker.start();
        registry.afterLookup = () -> broker.handleMessage(frame(StompCommand.DISCONNECT, "A", null, null, null));

        subscribe("A", "s-1", TOPIC, "r-1");

        assertThat(receiptIds()).containsExactly("r-1");
        assertThat(registry.snapshot()).doesNotContainKey("A");
    }

    @Test
    void anotherSubscriptionIdOfSameSessionDoesNotConfirm() {
        broker.start();
        subscribe("A", "s-2", TOPIC, null);
        registry.ignoredSession = "A"; // 이번 구독은 예외 없이 등록되지 않는다

        subscribe("A", "s-1", TOPIC, "r-1");

        assertThat(receipts).isEmpty();
    }

    @Test
    void repeatedSameSubscriptionIsConfirmedOnlyOnce() {
        broker.start();
        subscribe("A", "s-1", TOPIC, "r-1");

        subscribe("A", "s-1", TOPIC, "r-2");

        assertThat(receiptIds()).containsExactly("r-1");
    }

    // ---- 이력 상한 (CH-D041 (6)): 연결당 100개, ID 128자

    private void subscribeMany(String session, int from, int to) {
        for (int i = from; i <= to; i++) {
            subscribe(session, "s-" + i, TOPIC, "r-" + i);
        }
    }

    @Test
    void hundredIdsAreConfirmedAndTheNextOneDisablesReceiptsForThatSession() {
        broker.start();
        subscribeMany("A", 1, 100);
        assertThat(receiptIds()).hasSize(100).endsWith("r-100");

        subscribeMany("A", 101, 103);
        assertThat(receiptIds()).hasSize(100);

        subscribe("B", "s-1", TOPIC, "other"); // 다른 연결에는 영향이 없다
        assertThat(receiptIds()).hasSize(101).endsWith("other");
    }

    @Test
    void reusedIdIsNotCountedAgain() {
        broker.start();
        subscribeMany("A", 1, 99);
        for (int i = 0; i < 5; i++) {
            subscribe("A", "s-1", TOPIC, "again");
        }
        Message<byte[]> hundredth = frame(StompCommand.SUBSCRIBE, "A", "s-100", TOPIC, "r-100");

        interceptor.preSend(hundredth, inbound);
        subscribe("A", "s-2", TOPIC, "again"); // 100개가 찬 뒤의 재사용도 초과가 아니다
        broker.handleMessage(hundredth);
        interceptor.afterMessageHandled(hundredth, inbound, broker, null);

        assertThat(receiptIds()).hasSize(100).endsWith("r-100").doesNotContain("again");
    }

    @Test
    void idOf128CharactersIsConfirmedAndLongerOneDisablesReceipts() {
        broker.start();
        subscribe("A", "a".repeat(128), TOPIC, "r-128");
        assertThat(receiptIds()).containsExactly("r-128");

        subscribe("A", "b".repeat(129), TOPIC, "r-129");
        subscribe("A", "s-1", TOPIC, "r-after");

        assertThat(receiptIds()).containsExactly("r-128");
    }

    @Test
    void subscriptionInProgressIsNotConfirmedOnceReceiptsAreDisabled() {
        broker.start();
        registry.afterLookup = () -> subscribe("A", "b".repeat(129), TOPIC, null); // 등록 확인과 발행 사이

        subscribe("A", "s-1", TOPIC, "r-1");

        assertThat(registry.lookups).isEqualTo(1);
        assertThat(receipts).isEmpty();
    }

    @Test
    void disabledHistoryKeepsNoIds() {
        broker.start();
        subscribeMany("A", 1, 100);
        assertThat(recordedIds("A")).hasSize(100);

        subscribeMany("A", 101, 102);

        assertThat(recordedIds("A")).isEmpty();
    }

    private Map<?, ?> recordedIds(String session) {
        assertThat(attributes.get(session)).hasSize(1);
        Object history = attributes.get(session).values().iterator().next();
        return (Map<?, ?>) assertThat(history).extracting("ids").actual();
    }

    /** 서로 다른 ID가 동시에 와도 100개까지는 모두 확인하고, 101개째가 섞이면 끝난 뒤 반드시 꺼져 있다. */
    @ParameterizedTest
    @ValueSource(ints = {100, 101})
    void limitHoldsUnderConcurrentSubscriptions(int count) throws Exception {
        broker.start();
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            for (int round = 0; round < 50; round++) {
                String session = "S" + round;
                receipts.clear();
                CyclicBarrier start = new CyclicBarrier(8);
                List<Future<?>> workers = new ArrayList<>();
                for (int worker = 0; worker < 8; worker++) {
                    List<Message<byte[]>> mine = new ArrayList<>();
                    for (int id = worker; id < count; id += 8) {
                        mine.add(frame(StompCommand.SUBSCRIBE, session, "s-" + id, TOPIC, "r-" + id));
                    }
                    workers.add(pool.submit(() -> {
                        start.await(10, TimeUnit.SECONDS);
                        mine.forEach(inbound::send);
                        return null;
                    }));
                }
                for (Future<?> worker : workers) {
                    worker.get(10, TimeUnit.SECONDS);
                }
                assertThat(receiptIds()).doesNotHaveDuplicates();
                if (count == 100) {
                    assertThat(receiptIds()).hasSize(100);
                    assertThat(recordedIds(session)).hasSize(100);
                } else {
                    assertThat(receiptIds()).hasSizeLessThanOrEqualTo(100);
                    assertThat(recordedIds(session)).isEmpty();
                }
                int confirmed = receipts.size();
                subscribe(session, "late", TOPIC, "late");
                assertThat(receipts).hasSize(confirmed);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"/queue/errors-userA", "/topic/other", "/topic/chat/0", "/topic/chat/10/x", "/topic/chat/*"})
    void onlyChatTopicIsSupported(String destination) {
        broker.start();

        subscribe("A", "s-1", destination, "r-1");

        assertThat(receipts).isEmpty();
        assertThat(registry.lookups).isZero();
    }

    @Test
    void otherHandlersAndOtherFramesDoNotConfirm() {
        broker.start();
        inbound.subscribe(message -> { }); // 같은 프레임을 받는 다른 처리기(@MessageMapping 등)
        subscribe("A", "s-1", TOPIC, "r-1");
        assertThat(receiptIds()).containsExactly("r-1");

        inbound.send(frame(StompCommand.SEND, "A", "s-1", TOPIC, "r-2"));
        inbound.send(frame(StompCommand.UNSUBSCRIBE, "A", "s-1", TOPIC, "r-3"));

        assertThat(receiptIds()).containsExactly("r-1");
    }
}
