package com.yhs.livestreaming.chat.in.websocket;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.chat.in.websocket.ChatConnectionLimiter.Slot;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/** CH-T051: IP별 연결 자리의 확보·성립·반환과 경쟁(CH-D055 (1)·(2)·(5)). 시간 초과는 실제 스케줄러로 확인한다. */
class ChatConnectionLimiterTest {

    private static final String IP = "198.51.100.23";
    private static final Duration LONG = Duration.ofMinutes(5);
    private static final Duration SHORT = Duration.ofMillis(50);

    private final ChatLimitWarnings warnings = new ChatLimitWarnings(Clock.systemUTC());
    private final ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();

    @BeforeEach
    void startScheduler() { // 운영의 messageBrokerTaskScheduler와 같은 취소 정책(실제 빈의 값은 app 통합 테스트가 확인한다)
        scheduler.setPoolSize(2);
        scheduler.setRemoveOnCancelPolicy(true);
        scheduler.initialize();
    }

    @AfterEach
    void stopScheduler() {
        scheduler.shutdown();
    }

    private ChatConnectionLimiter limiter(int max, Duration timeout) {
        return new ChatConnectionLimiter(max, scheduler, timeout, warnings);
    }

    private int queued() {
        return scheduler.getScheduledThreadPoolExecutor().getQueue().size();
    }

    @Test
    void reservedSlotsCountTowardTheLimitPerSubject() {
        ChatConnectionLimiter limiter = limiter(2, LONG);
        Slot first = limiter.tryAcquire(IP).orElseThrow(); // 아직 성립하지 않은 자리
        Slot second = limiter.tryAcquire(IP).orElseThrow();
        assertThat(second.establish()).isTrue();

        assertThat(limiter.tryAcquire(IP)).isEmpty();
        assertThat(limiter.inUse(IP)).isEqualTo(2);
        assertThat(limiter.tryAcquire("203.0.113.9")).isPresent(); // 다른 IP에는 영향이 없다

        first.release();
        assertThat(limiter.tryAcquire(IP)).isPresent();
    }

    @Test
    void releasingTwiceGivesBackOnlyOneSlotAndEmptySubjectsAreRemoved() {
        ChatConnectionLimiter limiter = limiter(2, LONG);
        Slot first = limiter.tryAcquire(IP).orElseThrow();
        Slot second = limiter.tryAcquire(IP).orElseThrow();

        first.release();
        first.release();
        assertThat(limiter.inUse(IP)).isEqualTo(1);

        second.release();
        assertThat(limiter.trackedSubjects()).isZero();
    }

    @Test
    void slotNotEstablishedInTimeIsReleasedAndCannotBeEstablishedLater() throws Exception {
        ChatConnectionLimiter limiter = limiter(1, Duration.ofMillis(300));
        Slot slot = limiter.tryAcquire(IP).orElseThrow();
        slot.awaitEstablishment();
        assertThat(limiter.inUse(IP)).isEqualTo(1);

        awaitNoSubjects(limiter);

        assertThat(slot.establish()).isFalse();
        slot.release(); // 늦게 온 종료 통지
        assertThat(limiter.trackedSubjects()).isZero();
    }

    @Test
    void establishedSlotOutlivesTheTimeout() throws Exception {
        ChatConnectionLimiter limiter = limiter(1, SHORT);
        Slot slot = limiter.tryAcquire(IP).orElseThrow();
        assertThat(slot.establish()).isTrue();
        slot.awaitEstablishment();

        Thread.sleep(SHORT.toMillis() * 4);

        assertThat(limiter.inUse(IP)).isEqualTo(1);
    }

    @Test
    void timeoutIsCancelledAndRemovedFromTheQueueWhenEstablishedOrReleased() {
        ChatConnectionLimiter limiter = limiter(10, LONG);
        Slot established = limiter.tryAcquire(IP).orElseThrow();
        Slot released = limiter.tryAcquire(IP).orElseThrow();
        established.awaitEstablishment();
        released.awaitEstablishment();
        assertThat(queued()).isEqualTo(2);

        established.establish();
        assertThat(queued()).isEqualTo(1);
        released.release();
        assertThat(queued()).isZero();
    }

    @Test
    void timeoutIsScheduledOnlyOnceAndOnlyWhileWaiting() {
        ChatConnectionLimiter limiter = limiter(10, LONG);
        Slot pending = limiter.tryAcquire(IP).orElseThrow();
        Slot established = limiter.tryAcquire(IP).orElseThrow();
        Slot released = limiter.tryAcquire(IP).orElseThrow();
        established.establish();
        released.release();

        established.awaitEstablishment();
        released.awaitEstablishment();
        pending.awaitEstablishment();
        pending.awaitEstablishment(); // 핸드셰이크 완료가 두 번 통지돼도 예약은 하나다

        assertThat(queued()).isEqualTo(1);
    }

    @Test
    void slotIsReleasedWhenTheTimeoutCannotBeScheduled() {
        ChatConnectionLimiter limiter = limiter(1, LONG);
        Slot slot = limiter.tryAcquire(IP).orElseThrow();
        assertThat(limiter.inUse(IP)).isEqualTo(1);
        scheduler.shutdown();

        slot.awaitEstablishment();

        assertThat(limiter.trackedSubjects()).isZero();
        assertThat(slot.establish()).isFalse();
    }

    @Test
    void establishTimeoutAndCloseRacingReleaseExactlyOnce() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            for (int round = 0; round < 300; round++) {
                ChatConnectionLimiter limiter = limiter(2, Duration.ofNanos(1)); // 예약하자마자 시간 초과가 끼어든다
                Slot other = limiter.tryAcquire(IP).orElseThrow(); // 이중 차감이면 이 자리까지 빠진다
                Slot slot = limiter.tryAcquire(IP).orElseThrow();
                CyclicBarrier start = new CyclicBarrier(3);
                Future<?> timeout = pool.submit(() -> {
                    start.await();
                    slot.awaitEstablishment();
                    return null;
                });
                Future<?> establish = pool.submit(() -> {
                    start.await();
                    return slot.establish();
                });
                Future<?> close = pool.submit(() -> {
                    start.await();
                    slot.release();
                    return null;
                });
                timeout.get();
                establish.get();
                close.get();

                assertThat(limiter.inUse(IP)).isEqualTo(1);
                assertThat(slot.establish()).isFalse();
                other.release();
                assertThat(limiter.trackedSubjects()).isZero();
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void eitherEstablishmentOrTimeoutWinsButNeverBoth() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 300; round++) {
                ChatConnectionLimiter limiter = limiter(1, Duration.ofNanos(1));
                Slot slot = limiter.tryAcquire(IP).orElseThrow();
                CyclicBarrier start = new CyclicBarrier(2);
                Future<?> timeout = pool.submit(() -> {
                    start.await();
                    slot.awaitEstablishment();
                    return null;
                });
                Future<Boolean> establish = pool.submit(() -> {
                    start.await();
                    return slot.establish();
                });
                timeout.get();

                if (establish.get()) {
                    assertThat(limiter.inUse(IP)).isEqualTo(1);
                } else {
                    assertThat(limiter.trackedSubjects()).isZero();
                }
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void concurrentAcquireReleaseAndRemovalNeverExceedTheLimitOrLoseSlots() throws Exception {
        int max = 3;
        int threads = 12;
        ChatConnectionLimiter limiter = limiter(max, LONG);
        AtomicInteger holding = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            CyclicBarrier start = new CyclicBarrier(threads);
            List<Future<?>> workers = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                workers.add(pool.submit(() -> {
                    start.await();
                    for (int n = 0; n < 5_000; n++) {
                        Optional<Slot> slot = limiter.tryAcquire(IP);
                        if (slot.isPresent()) {
                            assertThat(holding.incrementAndGet()).isLessThanOrEqualTo(max);
                            if (ThreadLocalRandom.current().nextBoolean()) {
                                slot.get().establish();
                            }
                            holding.decrementAndGet();
                            slot.get().release();
                        }
                    }
                    return null;
                }));
            }
            for (Future<?> worker : workers) {
                worker.get();
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(limiter.trackedSubjects()).isZero();
        for (int i = 0; i < max; i++) {
            assertThat(limiter.tryAcquire(IP)).isPresent();
        }
        assertThat(limiter.tryAcquire(IP)).isEmpty();
    }

    private static void awaitNoSubjects(ChatConnectionLimiter limiter) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (limiter.trackedSubjects() != 0 && System.nanoTime() < deadline) {
            Thread.sleep(5);
        }
        assertThat(limiter.trackedSubjects()).isZero();
    }
}
