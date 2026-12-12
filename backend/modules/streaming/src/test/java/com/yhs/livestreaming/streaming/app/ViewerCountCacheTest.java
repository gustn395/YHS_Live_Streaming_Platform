package com.yhs.livestreaming.streaming.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * 시청자 수 캐시(ST-T051, ST-D046). 시간은 고정 시계로 움직이고, 동시성은 집계를 래치로 붙잡아 만든다. 대기자가 집계 중인 항목을 본 것은
 * 그 대기자가 만료 여부를 보려고 읽는 시계 호출로 확인한다(집계 스레드는 래치에 묶여 있고 테스트 스레드는 시계를 읽지 않는다).
 */
class ViewerCountCacheTest {

    private static final Instant T0 = Instant.parse("2026-12-12T12:00:00Z");
    private static final long A = 1L;
    private static final long B = 2L;
    private static final long C = 3L;

    private final MutableClock clock = new MutableClock(T0);
    private final ExecutorService pool = Executors.newCachedThreadPool();

    @AfterEach
    void shutdown() {
        pool.shutdownNow();
    }

    private ViewerCountCache cache(int maxEntries) {
        return new ViewerCountCache(new ViewerCountProperties(null, null, maxEntries), clock);
    }

    private static Supplier<OptionalInt> counting(AtomicInteger calls, OptionalInt result) {
        return () -> {
            calls.incrementAndGet();
            return result;
        };
    }

    @Test
    void successIsReusedForFiveSecondsAfterCompletion() {
        ViewerCountCache cache = cache(1024);
        AtomicInteger calls = new AtomicInteger();

        assertThat(cache.get(A, counting(calls, OptionalInt.of(3)))).hasValue(3);
        clock.advance(Duration.ofMillis(4_999));
        assertThat(cache.get(A, counting(calls, OptionalInt.of(9)))).hasValue(3);
        clock.advance(Duration.ofMillis(1));
        assertThat(cache.get(A, counting(calls, OptionalInt.of(9)))).hasValue(9);
        assertThat(calls).hasValue(2);
    }

    @Test
    void failureIsReusedForOneSecond() {
        ViewerCountCache cache = cache(1024);
        AtomicInteger calls = new AtomicInteger();

        assertThat(cache.get(A, counting(calls, OptionalInt.empty()))).isEmpty();
        clock.advance(Duration.ofMillis(999));
        assertThat(cache.get(A, counting(calls, OptionalInt.of(5)))).isEmpty();
        clock.advance(Duration.ofMillis(1));
        assertThat(cache.get(A, counting(calls, OptionalInt.of(5)))).hasValue(5);
        assertThat(calls).hasValue(2);
    }

    @Test
    void ttlStartsWhenCountingFinishesNotWhenItStarts() {
        ViewerCountCache cache = cache(1024);
        AtomicInteger calls = new AtomicInteger();

        cache.get(A, () -> {
            calls.incrementAndGet();
            clock.advance(Duration.ofSeconds(30)); // 집계가 오래 걸려도 끝난 뒤부터 5초
            return OptionalInt.of(4);
        });
        clock.advance(Duration.ofMillis(4_999));

        assertThat(cache.get(A, counting(calls, OptionalInt.of(9)))).hasValue(4);
        assertThat(calls).hasValue(1);
    }

    @Test
    void exceptionWhileCountingIsCachedFailureAndReleasesWaiters() throws Exception {
        ViewerCountCache cache = cache(1024);
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();

        Future<OptionalInt> owner = pool.submit(() -> cache.get(A, () -> {
            calls.incrementAndGet();
            entered.countDown();
            await(release);
            throw new IllegalStateException("boom");
        }));
        assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
        clock.expectReads(1);
        Future<OptionalInt> waiter = pool.submit(() -> cache.get(A, counting(calls, OptionalInt.of(1))));
        assertThat(clock.awaitReads()).isTrue();
        release.countDown();

        assertThat(owner.get(5, TimeUnit.SECONDS)).isEmpty();
        assertThat(waiter.get(5, TimeUnit.SECONDS)).isEmpty();
        assertThat(calls).hasValue(1);
        clock.advance(Duration.ofSeconds(1));
        assertThat(cache.get(A, counting(calls, OptionalInt.of(7)))).hasValue(7);
    }

    @Test
    void concurrentMissesOfSameBroadcastCountOnce() throws Exception {
        ViewerCountCache cache = cache(1024);
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        Supplier<OptionalInt> slow = () -> {
            calls.incrementAndGet();
            entered.countDown();
            await(release);
            return OptionalInt.of(6);
        };

        List<Future<OptionalInt>> results = new ArrayList<>();
        results.add(pool.submit(() -> cache.get(A, slow)));
        assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
        clock.advance(Duration.ofMinutes(1)); // 집계 중인 항목은 시간이 지나도 만료로 보지 않는다
        clock.expectReads(8);
        for (int i = 0; i < 8; i++) {
            results.add(pool.submit(() -> cache.get(A, slow)));
        }
        assertThat(clock.awaitReads()).isTrue();
        release.countDown();

        for (Future<OptionalInt> result : results) {
            assertThat(result.get(5, TimeUnit.SECONDS)).hasValue(6);
        }
        assertThat(calls).hasValue(1);
    }

    @Test
    void otherBroadcastDoesNotWaitForSlowCount() throws Exception {
        ViewerCountCache cache = cache(1024);
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Future<OptionalInt> slow = pool.submit(() -> cache.get(A, () -> {
            entered.countDown();
            await(release);
            return OptionalInt.of(1);
        }));
        assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();

        Future<OptionalInt> other = pool.submit(() -> cache.get(B, () -> OptionalInt.of(2)));

        assertThat(other.get(2, TimeUnit.SECONDS)).hasValue(2);
        assertThat(slow.isDone()).isFalse();
        release.countDown();
        assertThat(slow.get(5, TimeUnit.SECONDS)).hasValue(1);
    }

    /** 만료 시각 계산이 실패해도(TTL이 시각 범위를 넘음) 기다리던 요청까지 결과를 받고, 항목은 지워져 다음 요청이 다시 집계한다. */
    @Test
    void expiryCalculationFailureStillCompletesAndLeavesNoEntry() throws Exception {
        Duration overflowing = Duration.ofSeconds(Long.MAX_VALUE);
        ViewerCountCache cache = new ViewerCountCache(new ViewerCountProperties(overflowing, overflowing, 1), clock);
        AtomicInteger calls = new AtomicInteger();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        Future<OptionalInt> owner = pool.submit(() -> cache.get(A, () -> {
            calls.incrementAndGet();
            entered.countDown();
            await(release);
            return OptionalInt.of(3);
        }));
        assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
        clock.expectReads(1);
        Future<OptionalInt> waiter = pool.submit(() -> cache.get(A, counting(calls, OptionalInt.of(9))));
        assertThat(clock.awaitReads()).isTrue();
        release.countDown();

        assertThat(owner.get(5, TimeUnit.SECONDS)).hasValue(3);
        assertThat(waiter.get(5, TimeUnit.SECONDS)).hasValue(3);
        assertThat(cache.size()).isZero();
        assertThat(pool.submit(() -> cache.get(B, counting(calls, OptionalInt.empty()))).get(5, TimeUnit.SECONDS)).isEmpty();
        assertThat(cache.size()).isZero();
        assertThat(pool.submit(() -> cache.get(A, counting(calls, OptionalInt.of(4)))).get(5, TimeUnit.SECONDS)).hasValue(4);
        assertThat(calls).hasValue(3);
    }

    @Test
    void fullCacheRemovesExpiredEntryFirst() {
        ViewerCountCache cache = cache(2);
        AtomicInteger calls = new AtomicInteger();
        cache.get(A, counting(calls, OptionalInt.of(1)));
        clock.advance(Duration.ofSeconds(3));
        cache.get(B, counting(calls, OptionalInt.of(2)));
        clock.advance(Duration.ofSeconds(2)); // A만 만료

        assertThat(cache.get(C, counting(calls, OptionalInt.of(3)))).hasValue(3);
        assertThat(cache.get(B, counting(calls, OptionalInt.of(99)))).hasValue(2); // B는 남아 있다
        assertThat(calls).hasValue(3);
    }

    @Test
    void fullCacheRemovesFinishedEntryWhenNothingExpired() {
        ViewerCountCache cache = cache(2);
        AtomicInteger calls = new AtomicInteger();
        cache.get(A, counting(calls, OptionalInt.of(1)));
        cache.get(B, counting(calls, OptionalInt.of(2)));

        assertThat(cache.get(C, counting(calls, OptionalInt.of(3)))).hasValue(3);
        assertThat(cache.size()).isEqualTo(2);
    }

    @Test
    void countingEntryIsNeverRemovedAndNoRoomGivesNullWithoutCounting() throws Exception {
        ViewerCountCache cache = cache(1);
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Future<OptionalInt> slow = pool.submit(() -> cache.get(A, () -> {
            entered.countDown();
            await(release);
            return OptionalInt.of(1);
        }));
        assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
        AtomicInteger calls = new AtomicInteger();

        assertThat(cache.get(B, counting(calls, OptionalInt.of(2)))).isEmpty();
        assertThat(calls).hasValue(0);
        release.countDown();
        assertThat(slow.get(5, TimeUnit.SECONDS)).hasValue(1);
        assertThat(cache.get(A, counting(calls, OptionalInt.of(9)))).hasValue(1); // 집계 중이던 A는 지워지지 않았다
        assertThat(calls).hasValue(0);
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private static final class MutableClock extends Clock {

        private volatile Instant now;
        private volatile CountDownLatch reads = new CountDownLatch(0);

        MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        /** 지금부터 시계를 읽는 호출 {@code count}번을 기다릴 준비를 한다. */
        void expectReads(int count) {
            reads = new CountDownLatch(count);
        }

        boolean awaitReads() throws InterruptedException {
            return reads.await(5, TimeUnit.SECONDS);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            reads.countDown();
            return now;
        }
    }
}
