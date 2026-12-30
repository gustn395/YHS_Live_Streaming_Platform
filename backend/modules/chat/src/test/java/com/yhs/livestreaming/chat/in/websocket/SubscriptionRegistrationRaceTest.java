package com.yhs.livestreaming.chat.in.websocket;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.broker.DefaultSubscriptionRegistry;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.util.AntPathMatcher;

/**
 * 구독 등록 판정의 원인과 수정(CH-U22 → CH-D066 (5), CH-T053 (1)). 대조 기준은 Spring 세션 registry의 원본이다(조회 캐시와 독립).
 *
 * <p>Spring 7.0.12의 구독 추가는 (1) 세션 registry에 {@code putIfAbsent} → (2) 그때 있는 조회 캐시 항목에 추가, 두 단계다. 그 사이에 같은
 * 구독의 해제가 끝나면 (2)가 해제된 구독을 캐시에 다시 넣고, 캐시를 거치는 조회는 등록되지 않은 구독을 돌려준다. 증명 범위는 테스트마다 다르다:
 * <ul>
 *   <li>패턴 경로: (2) 안의 {@code PathMatcher.match}에서 래치로 멈춰 결정적으로 재현한다. 채팅 Topic은 패턴이 아니므로 같은 두 단계 구조가
 *       조회를 틀리게 한다는 것만 보이고 채팅 경로의 원인을 확정하지 않는다. Spring이 이 구조를 고치면 첫 테스트가 실패해 알려 준다.</li>
 *   <li>리터럴 경로(채팅 Topic과 같다, 캐시 한도 0): 두 단계 사이에 멈출 지점이 없어 시간 제한을 둔 경쟁으로 본다. 결정적이지 않다. 수정 전
 *       판정(캐시를 거치는 조회)은 이 경쟁에서 해제가 끝난 뒤의 판정을 "등록됨"으로 냈다(regression-log 2026-12-18).</li>
 * </ul>
 */
class SubscriptionRegistrationRaceTest {

    private static final String TOPIC = "/topic/chat/10";
    private static final String PATTERN = "/topic/chat/*";
    /**
     * 한 회차에 발행 스레드가 할 수 있는 조회 수. 등록 전부터 조회가 이어지고 잠금을 다퉈야 두 단계 사이가 벌어져 결함이 드러나므로, 등록·해제마다
     * 한 번처럼 작게 줄이면 결함을 놓친다(regression-log 6.3절). 상한이 없으면 등록·해제가 잠금을 기다리며 오래 밀릴 수 있다.
     */
    private static final int LOOKUPS_PER_CYCLE = 30_000;

    private final ExecutorService threads = Executors.newCachedThreadPool();

    @AfterEach
    void tearDown() {
        threads.shutdownNow();
    }

    /** 캐시를 거치는 조회에 그 세션의 그 구독이 있는지(메시지 전달과 수정 전 판정이 쓰던 것). */
    private static boolean cachedLookupFinds(DefaultSubscriptionRegistry registry, String session, String id) {
        List<String> ids = registry.findSubscriptions(frame(StompCommand.MESSAGE, "server", "none", TOPIC)).get(session);
        return ids != null && ids.contains(id);
    }

    /** 원인: Spring만으로는 두 단계 사이에 끝난 해제가 조회 캐시에 해제된 구독을 남긴다. */
    @Test
    void patternPath_springAloneLeavesUnsubscribedSubscriptionInLookupCache() throws Exception {
        DefaultSubscriptionRegistry registry = new DefaultSubscriptionRegistry();
        CountDownLatch reached = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        pauseFirstMatch(registry, reached, release);
        registry.findSubscriptions(frame(StompCommand.MESSAGE, "server", "none", TOPIC)); // 그 Topic의 캐시 항목

        Future<?> subscribing = threads.submit(() ->
                registry.registerSubscription(frame(StompCommand.SUBSCRIBE, "A", "s-1", PATTERN)));
        assertThat(reached.await(5, TimeUnit.SECONDS)).isTrue();
        registry.unregisterSubscription(frame(StompCommand.UNSUBSCRIBE, "A", "s-1", null)); // 해제는 끝까지 간다
        release.countDown();
        subscribing.get(5, TimeUnit.SECONDS);

        assertThat(springRegistered(registry, "A", "s-1")).as("실제 등록").isFalse();
        assertThat(cachedLookupFinds(registry, "A", "s-1")).as("캐시를 거치는 조회").isTrue();
    }

    /** 수정: 같은 세션의 해제는 진행 중인 추가를 기다리고, 판정은 기록으로 한다. 해제된 구독은 기록에도 캐시에도 남지 않는다. */
    @Test
    void patternPath_recordedRegistryLeavesNothingAfterTheSameRace() throws Exception {
        RecordedSubscriptionRegistry registry = new RecordedSubscriptionRegistry();
        CountDownLatch reached = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        pauseFirstMatch(registry, reached, release);
        registry.findSubscriptions(frame(StompCommand.MESSAGE, "server", "none", TOPIC));

        Future<?> subscribing = threads.submit(() ->
                registry.registerSubscription(frame(StompCommand.SUBSCRIBE, "A", "s-1", PATTERN)));
        assertThat(reached.await(5, TimeUnit.SECONDS)).isTrue();
        Future<?> unsubscribing = threads.submit(() ->
                registry.unregisterSubscription(frame(StompCommand.UNSUBSCRIBE, "A", "s-1", null)));
        Thread.sleep(200);
        release.countDown();
        subscribing.get(5, TimeUnit.SECONDS);
        unsubscribing.get(5, TimeUnit.SECONDS);

        assertThat(springRegistered(registry, "A", "s-1")).as("실제 등록").isFalse();
        assertThat(registry.registered("A", "s-1", PATTERN)).as("등록 판정").isFalse();
        assertThat(cachedLookupFinds(registry, "A", "s-1")).as("캐시를 거치는 조회").isFalse();
    }

    /**
     * 같은 구독의 SUBSCRIBE와 UNSUBSCRIBE를 서로 다른 스레드에서 동시에 처리하는 동안 다른 스레드가 이어서 조회한다(메시지 발행, 회차마다
     * {@link #LOOKUPS_PER_CYCLE}번까지). 캐시 한도는 운영과 같은 0이다. 해제가 추가 뒤에 처리돼 최종적으로 등록이 없는 회차에서, 해제가
     * 끝난 <b>뒤에</b> 시작한 판정이 "등록됨"이면 오류로 센다. 추가 직후의 판정(해제가 그보다 먼저 끝난 경우만)과 해제를 기다린 뒤의 판정을 모두 본다. 캐시를 거치는 조회도 같은 기준으로 센다.
     */
    @Test
    void literalPath_judgementStartedAfterUnsubscribeCompletedNeverSeesTheSubscription() throws Exception {
        RecordedSubscriptionRegistry registry = new RecordedSubscriptionRegistry();
        registry.setCacheLimit(0);
        AtomicBoolean running = new AtomicBoolean(true);
        Message<byte[]> lookup = frame(StompCommand.MESSAGE, "server", "none", TOPIC);
        Semaphore lookups = new Semaphore(0);
        Future<?> publisher = threads.submit(() -> {
            lookups.acquire();
            while (running.get()) {
                registry.findSubscriptions(lookup);
                lookups.acquire();
            }
            return null;
        });
        AtomicLong clock = new AtomicLong();
        AtomicInteger staleJudgements = new AtomicInteger();
        AtomicInteger staleLookups = new AtomicInteger();
        AtomicInteger raced = new AtomicInteger(); // 해제가 추가 뒤에 처리돼 최종 등록이 없는 회차(판정 대상)
        int cycles = 0;
        CyclicBarrier start = new CyclicBarrier(2);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        try {
            for (; System.nanoTime() < deadline; cycles++) {
                String id = "s-" + cycles;
                lookups.release(LOOKUPS_PER_CYCLE - lookups.availablePermits()); // 등록 전부터 조회가 이어지게 먼저 채운다
                long[] unsubscribedAt = new long[1];
                Future<?> unsubscribing = threads.submit(() -> {
                    start.await(5, TimeUnit.SECONDS);
                    registry.unregisterSubscription(frame(StompCommand.UNSUBSCRIBE, "A", id, null));
                    unsubscribedAt[0] = clock.incrementAndGet();
                    return null;
                });
                start.await(5, TimeUnit.SECONDS);
                registry.registerSubscription(frame(StompCommand.SUBSCRIBE, "A", id, TOPIC));
                long judgedAt = clock.incrementAndGet();
                boolean judged = registry.registered("A", id, TOPIC);
                boolean looked = cachedLookupFinds(registry, "A", id);
                unsubscribing.get(5, TimeUnit.SECONDS);
                if (!springRegistered(registry, "A", id)) {
                    raced.incrementAndGet();
                    boolean early = unsubscribedAt[0] < judgedAt;
                    staleJudgements.addAndGet((early && judged) || registry.registered("A", id, TOPIC) ? 1 : 0);
                    staleLookups.addAndGet((early && looked) || cachedLookupFinds(registry, "A", id) ? 1 : 0);
                }
                registry.unregisterSubscription(frame(StompCommand.UNSUBSCRIBE, "A", id, null)); // 남은 등록 정리
            }
        } finally {
            running.set(false);
            lookups.release(); // 기다리던 발행 스레드를 깨운다
            publisher.get(5, TimeUnit.SECONDS);
        }

        assertThat(raced.get()).as("판정 대상 회차(%d회 중)", cycles).isPositive();
        assertThat(staleJudgements.get()).as("해제가 끝난 뒤에도 등록으로 본 판정(%d회 중)", cycles).isZero();
        assertThat(staleLookups.get()).as("해제가 끝난 뒤에도 구독을 돌려준 조회(%d회 중)", cycles).isZero();
    }

    private static void pauseFirstMatch(DefaultSubscriptionRegistry registry, CountDownLatch reached,
                                        CountDownLatch release) {
        AtomicBoolean armed = new AtomicBoolean(true);
        registry.setCacheLimit(DefaultSubscriptionRegistry.DEFAULT_CACHE_LIMIT); // 캐시 항목이 남아 있어야 (2)가 돈다
        registry.setPathMatcher(new AntPathMatcher() {
            @Override
            public boolean match(String pattern, String path) {
                if (armed.compareAndSet(true, false)) { // 구독 추가의 (2) 단계: 세션 registry에는 이미 들어갔다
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

    /** Spring 세션 registry의 원본(조회 캐시를 거치지 않는다). 내부 필드 이름이 바뀌면 여기서 실패한다. */
    static boolean springRegistered(DefaultSubscriptionRegistry registry, String session, String id) throws Exception {
        Field registryField = DefaultSubscriptionRegistry.class.getDeclaredField("sessionRegistry");
        registryField.setAccessible(true);
        Object sessionRegistry = registryField.get(registry);
        Field sessionsField = sessionRegistry.getClass().getDeclaredField("sessions");
        sessionsField.setAccessible(true);
        Object info = ((Map<?, ?>) sessionsField.get(sessionRegistry)).get(session);
        if (info == null) {
            return false;
        }
        Field subscriptionsField = info.getClass().getDeclaredField("subscriptionMap");
        subscriptionsField.setAccessible(true);
        return ((Map<?, ?>) subscriptionsField.get(info)).containsKey(id);
    }

    static Message<byte[]> frame(StompCommand command, String session, String id, String destination) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(command);
        accessor.setSessionId(session);
        accessor.setSubscriptionId(id);
        accessor.setDestination(destination);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }
}
