package com.yhs.livestreaming.chat.in.websocket;

import static com.yhs.livestreaming.chat.in.websocket.SubscriptionRegistrationRaceTest.frame;
import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.broker.DefaultSubscriptionRegistry;
import org.springframework.messaging.simp.broker.SimpleBrokerMessageHandler;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ExecutorSubscribableChannel;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.util.AntPathMatcher;

/**
 * 조회 캐시와 독립된 구독 등록 기록(CH-D066 (1)~(3), CH-T053 (1)). 대조 기준은 Spring 세션 registry의 원본이다. 원본을 읽는 리플렉션과
 * 무작위 비교는 Spring 버전이 바뀌어 상속한 계약(추가·해제·전체 해제의 의미, 내부 구조)이 달라지면 실패하도록 둔 것이다.
 */
class RecordedSubscriptionRegistryTest {

    private static final String TOPIC = "/topic/chat/10";
    private static final String OTHER_TOPIC = "/topic/chat/11";

    private final RecordedSubscriptionRegistry registry = new RecordedSubscriptionRegistry();
    private final ExecutorService threads = Executors.newCachedThreadPool();

    @AfterEach
    void tearDown() {
        threads.shutdownNow();
    }

    private void subscribe(String session, String id, String destination) {
        registry.registerSubscription(frame(StompCommand.SUBSCRIBE, session, id, destination));
    }

    private void unsubscribe(String session, String id) {
        registry.unregisterSubscription(frame(StompCommand.UNSUBSCRIBE, session, id, null));
    }

    @Test
    void subscribedIsRegisteredOnlyForItsDestination() {
        subscribe("A", "s-1", TOPIC);

        assertThat(registry.registered("A", "s-1", TOPIC)).isTrue();
        assertThat(registry.registered("A", "s-1", OTHER_TOPIC)).isFalse();
        assertThat(registry.registered("B", "s-1", TOPIC)).isFalse();
    }

    @Test
    void reusedIdKeepsTheFirstSubscriptionLikeSpring() throws Exception {
        registry.findSubscriptions(frame(StompCommand.MESSAGE, "server", "none", OTHER_TOPIC)); // 캐시가 있어도 같다
        subscribe("A", "s-1", TOPIC);

        subscribe("A", "s-1", OTHER_TOPIC);

        assertThat(registry.registered("A", "s-1", TOPIC)).isTrue();
        assertThat(registry.registered("A", "s-1", OTHER_TOPIC)).isFalse();
        assertThat(registry.snapshot()).isEqualTo(springSnapshot(registry));
    }

    @Test
    void unsubscribingUnknownIdChangesNothing() throws Exception {
        subscribe("A", "s-1", TOPIC);

        unsubscribe("A", "s-2");
        unsubscribe("B", "s-1");

        assertThat(registry.registered("A", "s-1", TOPIC)).isTrue();
        assertThat(registry.snapshot()).isEqualTo(springSnapshot(registry));
    }

    @Test
    void lastUnsubscribeLeavesNoRecordForTheSession() {
        subscribe("A", "s-1", TOPIC);

        unsubscribe("A", "s-1");

        assertThat(registry.registered("A", "s-1", TOPIC)).isFalse();
        assertThat(registry.snapshot()).isEmpty();
    }

    @Test
    void sessionEndRemovesEverySubscriptionAndTheRecord() throws Exception {
        subscribe("A", "s-1", TOPIC);
        subscribe("A", "s-2", OTHER_TOPIC);
        subscribe("B", "s-1", TOPIC);

        registry.unregisterAllSubscriptions("A");

        assertThat(registry.registered("A", "s-1", TOPIC)).isFalse();
        assertThat(registry.registered("A", "s-2", OTHER_TOPIC)).isFalse();
        assertThat(registry.registered("B", "s-1", TOPIC)).isTrue();
        assertThat(registry.snapshot()).containsOnlyKeys("B").isEqualTo(springSnapshot(registry));
    }

    // ---- 연결 종료 뒤 늦게 처리된 SUBSCRIBE (CH-D067) ----

    private final Map<String, Object> sessionA = new ConcurrentHashMap<>();
    private final SessionEndMarker marker = new SessionEndMarker();

    /** 세션 속성이 실린 프레임(실제 인바운드 메시지처럼). */
    private Message<byte[]> framed(StompCommand command, String id, String destination) {
        StompHeaderAccessor accessor = StompHeaderAccessor.wrap(frame(command, "A", id, destination));
        accessor.setSessionAttributes(sessionA);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    /** 브로커가 DISCONNECT를 처리하는 순서: 인바운드에 들어올 때 표시 → 브로커가 그 세션의 구독을 모두 지운다. */
    private void endSessionA() {
        marker.preSend(framed(StompCommand.DISCONNECT, null, null), null);
        registry.unregisterAllSubscriptions("A");
    }

    /** 처리 순서가 바뀌어 종료 뒤에 처리된 SUBSCRIBE는 Spring에도 기록에도 남지 않는다. Spring만으로는 다시 등록돼 그대로 남는다. */
    @Test
    void lateSubscribeAfterSessionEndIsNeitherRegisteredNorRecorded() throws Exception {
        registry.registerSubscription(framed(StompCommand.SUBSCRIBE, "s-1", TOPIC));
        endSessionA();

        registry.registerSubscription(framed(StompCommand.SUBSCRIBE, "s-2", TOPIC));

        assertThat(registry.registered("A", "s-2", TOPIC)).isFalse();
        assertThat(springSnapshot(registry)).doesNotContainKey("A");
        assertThat(registry.snapshot()).doesNotContainKey("A");
    }

    /**
     * 표시를 확인하고 추가하는 중에 연결이 끝나도 남지 않는다. 그 추가는 표시 전에 확인을 마쳤으므로 등록되지만, 같은 세션의 전체 해제가 그
     * 추가를 기다렸다가 지운다.
     */
    @Test
    void sessionEndDuringSubscriptionInProgressLeavesNothing() throws Exception {
        CountDownLatch reached = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        pauseFirstMatch(reached, release);
        registry.setCacheLimit(DefaultSubscriptionRegistry.DEFAULT_CACHE_LIMIT);
        registry.findSubscriptions(frame(StompCommand.MESSAGE, "server", "none", TOPIC));
        Future<?> subscribing = threads.submit(() ->
                registry.registerSubscription(framed(StompCommand.SUBSCRIBE, "s-1", "/topic/chat/*")));
        assertThat(reached.await(5, TimeUnit.SECONDS)).isTrue();

        Future<?> ending = threads.submit(this::endSessionA);
        Thread.sleep(200);
        assertThat(ending).as("전체 해제는 진행 중인 추가를 기다린다").isNotDone();
        release.countDown();
        subscribing.get(5, TimeUnit.SECONDS);
        ending.get(5, TimeUnit.SECONDS);

        assertThat(springSnapshot(registry)).doesNotContainKey("A");
        assertThat(registry.snapshot()).doesNotContainKey("A");
        assertThat(registry.findSubscriptions(frame(StompCommand.MESSAGE, "server", "none", TOPIC)).get("A")).isNull();
    }

    /** 표시는 그 세션에만 영향을 준다. 세션 속성이 없는 메시지는 표시가 없는 것으로 본다. */
    @Test
    void endMarkAffectsOnlyItsOwnSession() throws Exception {
        endSessionA();

        subscribe("B", "s-1", TOPIC); // 세션 속성 없음

        assertThat(registry.registered("B", "s-1", TOPIC)).isTrue();
        assertThat(registry.snapshot()).isEqualTo(springSnapshot(registry)).containsOnlyKeys("B");
    }

    /** 같은 세션의 추가가 두 단계 사이에 멈춘 동안 해제는 기다렸다가 처리된다. 해제된 구독이 조회 캐시에도 남지 않는다. */
    @Test
    void sameSessionUnsubscribeWaitsForTheSubscriptionInProgress() throws Exception {
        CountDownLatch reached = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        pauseFirstMatch(reached, release);
        registry.setCacheLimit(DefaultSubscriptionRegistry.DEFAULT_CACHE_LIMIT);
        registry.findSubscriptions(frame(StompCommand.MESSAGE, "server", "none", TOPIC));

        Future<?> subscribing = threads.submit(() -> subscribe("A", "s-1", "/topic/chat/*"));
        assertThat(reached.await(5, TimeUnit.SECONDS)).isTrue();
        Future<?> unsubscribing = threads.submit(() -> unsubscribe("A", "s-1"));
        Thread.sleep(200);
        assertThat(unsubscribing).as("같은 세션의 해제는 진행 중인 추가를 기다린다").isNotDone();
        release.countDown();
        subscribing.get(5, TimeUnit.SECONDS);
        unsubscribing.get(5, TimeUnit.SECONDS);

        assertThat(registry.registered("A", "s-1", "/topic/chat/*")).isFalse();
        assertThat(registry.findSubscriptions(frame(StompCommand.MESSAGE, "server", "none", TOPIC)).get("A"))
                .as("조회 캐시").isNull();
        assertThat(registry.snapshot()).isEmpty();
    }

    /** 한 세션의 추가가 멈춰 있어도 다른 세션의 추가·해제와 메시지 조회는 기다리지 않는다. */
    @Test
    void otherSessionsAndLookupsDoNotWait() throws Exception {
        CountDownLatch reached = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        pauseFirstMatch(reached, release);
        registry.setCacheLimit(DefaultSubscriptionRegistry.DEFAULT_CACHE_LIMIT);
        registry.findSubscriptions(frame(StompCommand.MESSAGE, "server", "none", TOPIC));
        Future<?> subscribing = threads.submit(() -> subscribe("A", "s-1", "/topic/chat/*"));
        assertThat(reached.await(5, TimeUnit.SECONDS)).isTrue();

        try {
            threads.submit(() -> subscribe("B", "s-1", OTHER_TOPIC)).get(5, TimeUnit.SECONDS);
            threads.submit(() -> unsubscribe("B", "s-1")).get(5, TimeUnit.SECONDS);
            threads.submit(() -> registry.findSubscriptions(frame(StompCommand.MESSAGE, "server", "none", OTHER_TOPIC)))
                    .get(5, TimeUnit.SECONDS);
        } finally {
            release.countDown();
        }
        subscribing.get(5, TimeUnit.SECONDS);
    }

    /** 무작위 추가·해제·전체 해제 뒤 기록이 Spring 세션 registry의 원본과 같다. */
    @Test
    void recordMatchesSpringSessionRegistryAfterRandomOperations() throws Exception {
        Random random = new Random(20261218L);
        List<String> destinations = List.of(TOPIC, OTHER_TOPIC, "/queue/errors-userA");
        for (int step = 0; step < 2_000; step++) {
            String session = "S" + random.nextInt(4);
            String id = "s-" + random.nextInt(6);
            switch (random.nextInt(10)) {
                case 0 -> registry.unregisterAllSubscriptions(session);
                case 1, 2, 3 -> unsubscribe(session, id);
                default -> subscribe(session, id, destinations.get(random.nextInt(destinations.size())));
            }
            if (random.nextInt(5) == 0) {
                registry.findSubscriptions(frame(StompCommand.MESSAGE, "server", "none", TOPIC));
            }
        }

        assertThat(registry.snapshot()).isEqualTo(springSnapshot(registry));
    }

    /**
     * 여러 스레드가 같은 세션들에 동시에 추가·해제·전체 해제를 하고(조회도 함께 돈다) 끝난 뒤, 기록이 Spring 세션 registry의 원본과 같다.
     * 같은 세션의 작업끼리, 다른 세션의 작업끼리 모두 겹친다.
     */
    @Test
    void recordMatchesSpringSessionRegistryAfterConcurrentOperations() throws Exception {
        List<String> destinations = List.of(TOPIC, OTHER_TOPIC, "/queue/errors-userA");
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> workers = new java.util.ArrayList<>();
        for (int worker = 0; worker < 8; worker++) {
            Random random = new Random(20261218L + worker);
            workers.add(threads.submit(() -> {
                start.await();
                for (int step = 0; step < 5_000; step++) {
                    String session = "S" + random.nextInt(6);
                    String id = "s-" + random.nextInt(6);
                    switch (random.nextInt(10)) {
                        case 0 -> registry.unregisterAllSubscriptions(session);
                        case 1, 2, 3 -> unsubscribe(session, id);
                        case 4 -> registry.findSubscriptions(frame(StompCommand.MESSAGE, "server", "none", TOPIC));
                        default -> subscribe(session, id, destinations.get(random.nextInt(destinations.size())));
                    }
                }
                return null;
            }));
        }
        start.countDown();
        for (Future<?> worker : workers) {
            worker.get(30, TimeUnit.SECONDS);
        }

        assertThat(registry.snapshot()).isEqualTo(springSnapshot(registry));
    }

    /** 브로커에 넣으면 브로커에 설정한 조회 캐시 한도가 이 registry에도 적용된다(CH-D049 (1)). */
    @Test
    void brokerSettingsApplyWhenInstalled() {
        SimpleBrokerMessageHandler broker = new SimpleBrokerMessageHandler(new ExecutorSubscribableChannel(),
                new ExecutorSubscribableChannel(), new ExecutorSubscribableChannel(), List.of("/topic"));
        broker.setCacheLimit(0);
        broker.setSelectorHeaderName(null);

        broker.setSubscriptionRegistry(registry);

        assertThat(registry.getCacheLimit()).isZero();
        assertThat(registry.getSelectorHeaderName()).isNull();
    }

    private void pauseFirstMatch(CountDownLatch reached, CountDownLatch release) {
        AtomicBoolean armed = new AtomicBoolean(true);
        registry.setPathMatcher(new AntPathMatcher() {
            @Override
            public boolean match(String pattern, String path) {
                if (armed.compareAndSet(true, false)) {
                    reached.countDown();
                    try {
                        release.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                    }
                }
                return super.match(pattern, path);
            }
        });
    }

    /** Spring 세션 registry의 원본: 세션 → (구독 ID → Destination). 구독이 없는 세션은 뺀다. */
    static Map<String, Map<String, String>> springSnapshot(DefaultSubscriptionRegistry registry) throws Exception {
        Map<String, Map<String, String>> snapshot = new HashMap<>();
        Map<?, ?> sessions = (Map<?, ?>) read(read(registry, DefaultSubscriptionRegistry.class, "sessionRegistry"),
                "sessions");
        for (Map.Entry<?, ?> session : sessions.entrySet()) {
            Map<String, String> subscriptions = new HashMap<>();
            for (Map.Entry<?, ?> subscription : ((Map<?, ?>) read(session.getValue(), "subscriptionMap")).entrySet()) {
                subscriptions.put((String) subscription.getKey(), (String) read(subscription.getValue(), "destination"));
            }
            if (!subscriptions.isEmpty()) {
                snapshot.put((String) session.getKey(), subscriptions);
            }
        }
        return snapshot;
    }

    private static Object read(Object target, String name) throws Exception {
        return read(target, target.getClass(), name);
    }

    private static Object read(Object target, Class<?> owner, String name) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }
}
