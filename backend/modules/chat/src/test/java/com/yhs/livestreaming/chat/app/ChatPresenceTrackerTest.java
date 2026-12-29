package com.yhs.livestreaming.chat.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.chat.app.ChatPresenceTracker.Connection;
import com.yhs.livestreaming.chat.app.ChatPresenceTracker.Registrations;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.broker.DefaultSubscriptionRegistry;
import org.springframework.messaging.support.MessageBuilder;

/** CH-T027(로컬 추적 몫): 브로커에 등록된 구독만 연결 단위로 세고, 종료된 연결은 다시 들어오지 않는다(CH-D044·CH-D045 (4)). */
class ChatPresenceTrackerTest {

    private static final Registrations REGISTERED = (broadcastId, subscriptionId) -> true;
    private static final Registrations NOT_REGISTERED = (broadcastId, subscriptionId) -> false;

    private final ChatPresenceTracker tracker = new ChatPresenceTracker();
    private final Connection first = new Connection("c-1");
    private final Connection second = new Connection("c-2");

    @Test
    void eachConnectionCountsOncePerBroadcast() {
        assertThat(tracker.subscribed(first, "a", 10, REGISTERED)).containsExactly(10L);
        assertThat(tracker.subscribed(second, "a", 10, REGISTERED)).containsExactly(10L);
        assertThat(tracker.subscribed(second, "b", 11, REGISTERED)).containsExactly(11L);

        assertThat(tracker.connections(10)).containsExactlyInAnyOrder("c-1", "c-2");
        assertThat(tracker.connections(11)).containsExactly("c-2");
        assertThat(tracker.broadcasts()).containsExactlyInAnyOrder(10L, 11L);
    }

    @Test
    void duplicateSubscriptionsLeaveOnlyWithTheLastOne() {
        tracker.subscribed(first, "a", 10, REGISTERED);
        assertThat(tracker.subscribed(first, "b", 10, REGISTERED)).isEmpty(); // 값이 바뀌지 않으면 쓸 것도 없다

        assertThat(tracker.unsubscribed(first, "a", NOT_REGISTERED)).isEmpty();
        assertThat(tracker.connections(10)).containsExactly("c-1");
        assertThat(tracker.unsubscribed(first, "b", NOT_REGISTERED)).containsExactly(10L);
        assertThat(tracker.connections(10)).isEmpty();
        assertThat(tracker.broadcasts()).isEmpty();
    }

    @Test
    void subscriptionTheBrokerDidNotRegisterIsNotCounted() {
        assertThat(tracker.subscribed(first, "a", 10, NOT_REGISTERED)).isEmpty();
        assertThat(tracker.broadcasts()).isEmpty();
    }

    @Test
    void repeatedUnsubscribeAndEndChangeNothing() {
        tracker.subscribed(first, "a", 10, REGISTERED);
        tracker.subscribed(second, "a", 10, REGISTERED);
        tracker.unsubscribed(first, "a", NOT_REGISTERED);

        assertThat(tracker.unsubscribed(first, "a", NOT_REGISTERED)).isEmpty();
        assertThat(tracker.unsubscribed(first, "unknown", NOT_REGISTERED)).isEmpty();
        assertThat(tracker.ended(first)).isEmpty();
        assertThat(tracker.ended(first)).isEmpty();
        assertThat(tracker.connections(10)).containsExactly("c-2");
    }

    @Test
    void endRemovesTheConnectionFromEveryBroadcast() {
        tracker.subscribed(first, "a", 10, REGISTERED);
        tracker.subscribed(first, "b", 11, REGISTERED);

        assertThat(tracker.ended(first)).containsExactlyInAnyOrder(10L, 11L);
        assertThat(tracker.broadcasts()).isEmpty();
    }

    @Test
    void registrationAfterTheConnectionEndedIsIgnored() { // 종료 이벤트가 늦은 구독 처리보다 먼저 온 경우
        tracker.ended(first);

        assertThat(tracker.subscribed(first, "a", 10, REGISTERED)).isEmpty();
        assertThat(tracker.broadcasts()).isEmpty();
    }

    @Test
    void endingDuringRegistrationCheckNeverLeavesTheConnection() throws Exception {
        CountDownLatch checking = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Set<Long>> subscribing = pool.submit(() -> tracker.subscribed(first, "a", 10, (broadcast, id) -> {
                checking.countDown();
                await(release);
                return true; // 확인한 뒤에 연결이 끝난다
            }));
            assertThat(checking.await(5, TimeUnit.SECONDS)).isTrue();
            Future<Set<Long>> ending = pool.submit(() -> tracker.ended(first));
            release.countDown();
            subscribing.get(5, TimeUnit.SECONDS);
            ending.get(5, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
        assertThat(tracker.broadcasts()).isEmpty();
    }

    @Test
    void reusedIdFollowsTheBrokerWhenUnsubscribeIsReportedLate() {
        tracker.subscribed(first, "a", 10, REGISTERED);
        Registrations moved = (broadcastId, subscriptionId) -> broadcastId == 11; // 브로커는 a를 10에서 빼고 11로 등록했다

        assertThat(tracker.subscribed(first, "a", 11, moved)).containsExactlyInAnyOrder(10L, 11L);
        assertThat(tracker.unsubscribed(first, "a", moved)).isEmpty(); // 먼저 보낸 UNSUBSCRIBE의 늦은 처리 알림
        assertThat(tracker.connections(10)).isEmpty();
        assertThat(tracker.connections(11)).containsExactly("c-1");
    }

    @Test
    void idStillRegisteredElsewhereIsNotMoved() { // 브로커는 이미 쓰는 ID의 새 구독을 등록하지 않는다
        tracker.subscribed(first, "a", 10, REGISTERED);

        assertThat(tracker.subscribed(first, "a", 11, REGISTERED)).isEmpty();
        assertThat(tracker.connections(10)).containsExactly("c-1");
        assertThat(tracker.connections(11)).isEmpty();
    }

    // ---- 개인 오류 큐와 같은 ID: 브로커와 같은 registry로 확인한다. 알림 순서는 처리 순서와 다를 수 있다 ----
    // 운영은 조회 캐시를 쓰지 않지만(CH-D049) 조회하는 동안 잠깐 생긴다. 그 순간을 고정하려고 이 절의 registry는 캐시를 켜 둔다

    private static final String ERRORS = "/queue/errors-userc-1";

    private final DefaultSubscriptionRegistry registry = new DefaultSubscriptionRegistry();
    private final Registrations inRegistry = (broadcastId, id) -> registry.findSubscriptions(
                    message(SimpMessageType.MESSAGE, null, destination(broadcastId)))
            .getOrDefault("c-1", List.of()).contains(id);

    private static String destination(long broadcastId) {
        return broadcastId == ChatPresenceTracker.OTHER_DESTINATION ? ERRORS : "/topic/chat/" + broadcastId;
    }

    private static Message<byte[]> message(SimpMessageType type, String id, String destination) {
        return message(type, "c-1", id, destination);
    }

    private static Message<byte[]> message(SimpMessageType type, String session, String id, String destination) {
        SimpMessageHeaderAccessor accessor = SimpMessageHeaderAccessor.create(type);
        accessor.setSessionId(session);
        accessor.setSubscriptionId(id);
        accessor.setDestination(destination);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    private void register(String id, String destination) {
        registry.registerSubscription(message(SimpMessageType.SUBSCRIBE, id, destination));
    }

    private void unregister(String id) {
        registry.unregisterSubscription(message(SimpMessageType.UNSUBSCRIBE, id, null));
    }

    /** 오류 큐가 쓰는 ID를 해제하지 않고 Topic에 다시 쓴다. Topic 조회 캐시가 있으면 등록된 것처럼 조회된다. */
    private void reuseActiveErrorQueueId() {
        inRegistry.contains(10, "x"); // 다른 연결의 메시지·조회로 이미 캐시가 있는 상태
        register("x", ERRORS);
        register("x", "/topic/chat/10");
        assertThat(inRegistry.contains(10, "x")).as("registry 조회만으로는 가려내지 못한다").isTrue();
    }

    @Test
    void topicSubscriptionWithAnIdHeldByTheErrorQueueIsNotCounted() {
        reuseActiveErrorQueueId();

        tracker.subscribedElsewhere(first, "x", inRegistry);
        assertThat(tracker.subscribed(first, "x", 10, inRegistry)).isEmpty();

        assertThat(tracker.broadcasts()).isEmpty();
    }

    @Test
    void topicSubscriptionReportedBeforeTheErrorQueueIsTakenBack() {
        reuseActiveErrorQueueId();

        tracker.subscribed(first, "x", 10, inRegistry);
        assertThat(tracker.subscribedElsewhere(first, "x", inRegistry)).containsExactly(10L);

        assertThat(tracker.broadcasts()).isEmpty();
    }

    @Test
    void topicThatRegisteredFirstStaysCountedWhenTheErrorQueueIsRejected() {
        register("x", "/topic/chat/10");
        register("x", ERRORS); // 이미 쓰는 ID라 브로커가 등록하지 않는다
        tracker.subscribed(first, "x", 10, inRegistry);

        assertThat(tracker.subscribedElsewhere(first, "x", inRegistry)).isEmpty();
        assertThat(tracker.connections(10)).containsExactly("c-1");
    }

    @Test
    void idReleasedByTheErrorQueueIsCountedInAnyReportOrder() {
        List<Runnable> reports = List.of(
                () -> tracker.subscribedElsewhere(first, "x", inRegistry),
                () -> tracker.unsubscribed(first, "x", inRegistry),
                () -> tracker.subscribed(first, "x", 10, inRegistry));
        register("x", ERRORS);
        unregister("x");
        register("x", "/topic/chat/10");

        for (int[] order : new int[][] {{0, 1, 2}, {0, 2, 1}, {1, 0, 2}, {1, 2, 0}, {2, 0, 1}, {2, 1, 0}}) {
            for (int index : order) {
                reports.get(index).run();
            }
            assertThat(tracker.connections(10)).as("알림 순서 %s", Arrays.toString(order)).containsExactly("c-1");
        }
    }

    @Test
    void idReleasedAfterARejectedReuseCanBeCounted() {
        reuseActiveErrorQueueId();
        tracker.subscribedElsewhere(first, "x", inRegistry);
        tracker.subscribed(first, "x", 10, inRegistry);

        unregister("x");
        tracker.unsubscribed(first, "x", inRegistry);
        assertThat(tracker.broadcasts()).isEmpty();
        register("x", "/topic/chat/10");

        assertThat(tracker.subscribed(first, "x", 10, inRegistry)).containsExactly(10L);
    }

    @Test
    void idReleasedByATopicCanMoveToTheErrorQueue() {
        register("x", "/topic/chat/10");
        tracker.subscribed(first, "x", 10, inRegistry);
        unregister("x");
        register("x", ERRORS);

        assertThat(tracker.subscribedElsewhere(first, "x", inRegistry)).containsExactly(10L); // UNSUBSCRIBE 알림보다 먼저
        assertThat(tracker.unsubscribed(first, "x", inRegistry)).isEmpty();

        assertThat(tracker.broadcasts()).isEmpty();
    }

    @Test
    void lateErrorQueueReportDoesNotBringBackAReleasedId() {
        register("x", ERRORS);
        unregister("x");
        tracker.unsubscribed(first, "x", inRegistry);

        assertThat(tracker.subscribedElsewhere(first, "x", inRegistry)).isEmpty();

        // 기억한 ID가 있으면 다음 구독 때 그 Destination을 먼저 조회한다. 남은 ID가 없으므로 Topic만 조회해야 한다
        List<Long> lookedUp = new ArrayList<>();
        tracker.subscribed(first, "x", 10, (broadcastId, id) -> {
            lookedUp.add(broadcastId);
            return true;
        });
        assertThat(lookedUp).containsExactly(10L);
        assertThat(tracker.connections(10)).containsExactly("c-1");
    }

    @Test
    void errorQueueSubscriptionNeverBecomesATrackedBroadcast() {
        tracker.subscribedElsewhere(first, "e", REGISTERED);
        tracker.subscribed(first, "t", 10, REGISTERED);

        assertThat(tracker.broadcasts()).containsExactly(10L);
        assertThat(tracker.ended(first)).containsExactly(10L);
        assertThat(tracker.subscribedElsewhere(first, "e", REGISTERED)).isEmpty();
    }

    @Test
    void stoppedBroadcastStaysUntrackedWhenItsConnectionsLeave() {
        tracker.subscribed(first, "a", 10, REGISTERED);
        tracker.subscribed(first, "b", 11, REGISTERED);

        assertThat(tracker.stopTracking(10)).isTrue();
        assertThat(tracker.stopTracking(10)).isFalse();
        assertThat(tracker.broadcasts()).containsExactly(11L);
        assertThat(tracker.unsubscribed(first, "a", NOT_REGISTERED)).isEmpty();
        assertThat(tracker.ended(first)).containsExactly(11L);
    }

    @Test
    void returnedSetsAreSnapshots() {
        tracker.subscribed(first, "a", 10, REGISTERED);
        Set<String> before = tracker.connections(10);
        Set<Long> broadcasts = tracker.broadcasts();

        tracker.ended(first);

        assertThat(before).containsExactly("c-1");
        assertThat(broadcasts).containsExactly(10L);
    }

    @Test
    void concurrentSubscribeAndEndLeaveExactlyTheLiveConnections() throws Exception {
        int rounds = 300;
        Set<String> alive = new HashSet<>();
        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            for (int i = 0; i < rounds; i++) {
                Connection leaving = new Connection("leave-" + i);
                Connection staying = new Connection("stay-" + i);
                alive.add("stay-" + i);
                CyclicBarrier start = new CyclicBarrier(3);
                Future<?> subscribe = pool.submit(() -> run(start, () -> tracker.subscribed(leaving, "a", 10, REGISTERED)));
                Future<?> end = pool.submit(() -> run(start, () -> tracker.ended(leaving)));
                Future<?> stay = pool.submit(() -> run(start, () -> tracker.subscribed(staying, "a", 10, REGISTERED)));
                subscribe.get(5, TimeUnit.SECONDS);
                end.get(5, TimeUnit.SECONDS);
                stay.get(5, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(tracker.connections(10)).isEqualTo(alive);
    }

    /**
     * 여러 연결의 구독·해제·종료와 메시지 발행의 조회가 겹쳐도, 모든 처리가 끝나면 집계가 registry와 같다(CH-D049). 같은 구독의 해제는 브로커가
     * 등록을 처리한 뒤에 시작하고 알림은 겹칠 수 있다. 같은 구독의 등록과 해제가 동시에 처리되는 경우와 ID 재사용은 보장하지 않는다.
     */
    @Test
    void countMatchesTheRegistryWithoutLookupCacheOnceConcurrentWorkIsDone() throws Exception {
        DefaultSubscriptionRegistry shared = new DefaultSubscriptionRegistry();
        shared.setCacheLimit(0);
        ExecutorService broker = Executors.newFixedThreadPool(6);
        Set<String> staying = new HashSet<>();
        try (OverlappingLookups lookups = new OverlappingLookups(() -> sessions(shared))) {
            List<CompletableFuture<?>> work = new ArrayList<>();
            for (int i = 0; i < 1000; i++) {
                String session = "n-" + i;
                Connection connection = new Connection(session);
                String errors = "/queue/errors-user" + session;
                Registrations here = (broadcastId, id) -> shared.findSubscriptions(message(SimpMessageType.MESSAGE, null,
                        null, broadcastId == ChatPresenceTracker.OTHER_DESTINATION ? errors : TOPIC))
                        .getOrDefault(session, List.of()).contains(id);
                boolean releasesAll = i % 3 == 0;
                boolean ends = i % 3 == 1;
                CompletableFuture<?> frames = CompletableFuture.allOf(
                        CompletableFuture.runAsync(() -> {
                            lookups.during(() -> shared.registerSubscription(
                                    message(SimpMessageType.SUBSCRIBE, session, "e", errors)));
                            tracker.subscribedElsewhere(connection, "e", here);
                        }, broker),
                        topicSubscription(shared, lookups, connection, session, "a", here, true, broker),
                        topicSubscription(shared, lookups, connection, session, "b", here, releasesAll, broker));
                work.add(!ends ? frames : frames.thenRunAsync(() -> { // 남은 구독이 있는 채로 끝난다
                    lookups.during(() -> shared.unregisterAllSubscriptions(session));
                    tracker.ended(connection);
                }, broker));
                if (!releasesAll && !ends) {
                    staying.add(session);
                }
            }
            CompletableFuture.allOf(work.toArray(CompletableFuture[]::new)).get(60, TimeUnit.SECONDS);
            lookups.finish();
            // 조회가 잠금을 독점하지도, 등록·해제보다 뒤처지지도 않고 실제로 겹쳤다
            assertThat(lookups.count())
                    .isBetween(lookups.changes() - OverlappingLookups.MAX_BEHIND, lookups.changes());
            assertThat(lookups.overlapped()).isPositive();
        } finally {
            broker.shutdownNow();
            broker.awaitTermination(5, TimeUnit.SECONDS);
        }

        assertThat(sessions(shared)).isEqualTo(staying);
        assertThat(tracker.connections(10)).isEqualTo(staying);
    }

    @Test
    void lookupThreadEndsWhenNoMoreChangesArrive() throws Exception {
        try (OverlappingLookups lookups = new OverlappingLookups(() -> { })) {
            lookups.during(() -> { });
            lookups.awaitIdle();

            lookups.finish(); // 기다리는 조회 스레드를 깨우지 못하면 시간 초과로 실패한다
        }
    }

    @Test
    void lookupThreadEndsWhenAWorkerFails() throws Exception {
        ExecutorService broker = Executors.newSingleThreadExecutor();
        try {
            assertThatThrownBy(() -> {
                try (OverlappingLookups lookups = new OverlappingLookups(() -> { })) {
                    lookups.awaitIdle();
                    CompletableFuture.runAsync(() -> lookups.during(() -> {
                        throw new IllegalStateException("등록 실패");
                    }), broker).get(5, TimeUnit.SECONDS);
                }
            }).hasRootCauseMessage("등록 실패").hasNoSuppressedExceptions(); // 조회 스레드가 남으면 close()의 실패가 덧붙는다
        } finally {
            broker.shutdownNow();
        }
    }

    @Test
    void failedLookupDoesNotHoldBackChanges() throws Exception {
        ExecutorService broker = Executors.newSingleThreadExecutor();
        try (OverlappingLookups lookups = new OverlappingLookups(() -> {
            throw new IllegalStateException("조회 실패");
        })) {
            CompletableFuture.runAsync(() -> {
                for (int i = 0; i <= OverlappingLookups.MAX_BEHIND * 2; i++) {
                    lookups.during(() -> { });
                }
            }, broker).get(5, TimeUnit.SECONDS);

            assertThatThrownBy(lookups::finish).hasRootCauseMessage("조회 실패");
        } finally {
            broker.shutdownNow();
        }
    }

    private static final String TOPIC = "/topic/chat/10";

    private static Set<String> sessions(DefaultSubscriptionRegistry registry) {
        return registry.findSubscriptions(message(SimpMessageType.MESSAGE, null, null, TOPIC)).keySet();
    }

    private CompletableFuture<?> topicSubscription(DefaultSubscriptionRegistry shared, OverlappingLookups lookups,
                                                   Connection connection, String session, String id,
                                                   Registrations here, boolean release, ExecutorService broker) {
        CompletableFuture<Void> registered = CompletableFuture.runAsync(() -> lookups.during(
                () -> shared.registerSubscription(message(SimpMessageType.SUBSCRIBE, session, id, TOPIC))), broker);
        CompletableFuture<Void> reported = registered.thenRunAsync(
                () -> tracker.subscribed(connection, id, 10, here), broker);
        if (!release) {
            return reported;
        }
        return CompletableFuture.allOf(reported, registered.thenRunAsync(() -> {
            lookups.during(() -> shared.unregisterSubscription(
                    message(SimpMessageType.UNSUBSCRIBE, session, id, null)));
            tracker.unsubscribed(connection, id, here);
        }, broker));
    }

    /**
     * 메시지 발행처럼 다른 스레드에서 구독을 조회하고, 등록·해제와 겹친 조회를 센다. 조회는 등록이나 해제가 시작될 때마다 한 번만 한다. 캐시
     * 한도 0에서는 조회마다 같은 잠금을 잡으므로, 쉬지 않고 조회하면 등록·해제가 잠금을 얻지 못해 끝나는 시간을 예측할 수 없다. 반대로 조회가
     * 밀리면 등록·해제가 먼저 끝나 겹치지 않으므로 밀릴 수 있는 수도 제한한다.
     */
    private static final class OverlappingLookups implements AutoCloseable {

        /** 등록·해제보다 뒤처질 수 있는 조회 수. */
        static final int MAX_BEHIND = 6;

        private final ExecutorService publisher = Executors.newSingleThreadExecutor();
        private final Semaphore turns = new Semaphore(0); // 앞으로 할 조회 수
        private final Semaphore room = new Semaphore(MAX_BEHIND); // 더 밀릴 수 있는 조회 수
        private final AtomicBoolean finished = new AtomicBoolean();
        private final AtomicInteger active = new AtomicInteger();
        private final AtomicInteger changes = new AtomicInteger();
        private final AtomicInteger count = new AtomicInteger();
        private final AtomicInteger overlapped = new AtomicInteger();
        private final Future<?> publishing;

        OverlappingLookups(Runnable lookup) {
            publishing = publisher.submit(() -> {
                try {
                    turns.acquire(); // close()의 인터럽트로도 끝난다
                    while (!finished.get()) {
                        lookUp(lookup);
                        room.release();
                        turns.acquire();
                    }
                    return null;
                } finally {
                    room.release(Integer.MAX_VALUE / 2); // 조회가 끝났거나 실패하면 등록·해제는 더 기다리지 않는다(최댓값은 넘침 오류)
                }
            });
        }

        private void lookUp(Runnable lookup) {
            int before = changes.get();
            boolean changing = active.get() > 0;
            lookup.run();
            count.incrementAndGet();
            if (changing || active.get() > 0 || changes.get() != before) {
                overlapped.incrementAndGet();
            }
        }

        /** 등록이나 해제 하나를 실행한다. 조회가 {@link #MAX_BEHIND}번 밀려 있으면 따라올 때까지 기다린다. */
        void during(Runnable change) {
            room.acquireUninterruptibly();
            active.incrementAndGet();
            changes.incrementAndGet();
            turns.release();
            try {
                change.run();
            } finally {
                active.decrementAndGet();
            }
        }

        /** 조회 스레드가 밀린 조회를 마치고 다음 등록·해제를 기다릴 때까지 기다린다. */
        void awaitIdle() throws InterruptedException {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (count.get() < changes.get() || !turns.hasQueuedThreads()) {
                assertThat(System.nanoTime() - deadline).as("조회 스레드 대기").isNegative();
                Thread.sleep(1);
            }
        }

        /** 조회를 끝낸다. 조회가 실패했으면 여기서 드러난다. */
        void finish() throws Exception {
            finished.set(true);
            turns.release(); // 기다리던 조회 스레드를 깨운다
            publishing.get(5, TimeUnit.SECONDS);
        }

        int changes() {
            return changes.get();
        }

        int count() {
            return count.get();
        }

        int overlapped() {
            return overlapped.get();
        }

        @Override
        public void close() throws InterruptedException {
            publisher.shutdownNow();
            assertThat(publisher.awaitTermination(5, TimeUnit.SECONDS)).as("조회 스레드 종료").isTrue();
        }
    }

    private static Void run(CyclicBarrier start, Runnable action) throws Exception {
        start.await(5, TimeUnit.SECONDS);
        action.run();
        return null;
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("timeout");
            }
        } catch (InterruptedException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
