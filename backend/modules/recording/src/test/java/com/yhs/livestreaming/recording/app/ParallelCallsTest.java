package com.yhs.livestreaming.recording.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** 중지 요청을 함께 보내는 스레드의 상한·격리·정리(RC-D037, RC-T052). */
@Timeout(30)
class ParallelCallsTest {

    private final ParallelCalls calls = new ParallelCalls("parallel-test-");
    private final List<Integer> items = IntStream.range(0, 40).boxed().toList();

    private static long alive() {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(thread -> thread.getName().startsWith("parallel-test-")).count();
    }

    @AfterEach
    void leavesNoThread() throws InterruptedException {
        for (int i = 0; i < 100 && alive() > 0; i++) {
            Thread.sleep(20);
        }
        assertThat(alive()).isZero();
    }

    /** 네 자리가 모두 차야 진행되므로 상한만큼 실제로 함께 실행된다. */
    @Test
    void runsEveryItemOnceWithinTheLimit() {
        CountDownLatch full = new CountDownLatch(4);
        AtomicInteger running = new AtomicInteger();
        AtomicInteger most = new AtomicInteger();
        Set<Integer> seen = ConcurrentHashMap.newKeySet();
        AtomicInteger count = new AtomicInteger();
        calls.forEach(4, items, () -> false, item -> {
            most.accumulateAndGet(running.incrementAndGet(), Math::max);
            full.countDown();
            await(full);
            seen.add(item);
            count.incrementAndGet();
            running.decrementAndGet();
        });

        assertThat(most.get()).isEqualTo(4);
        assertThat(count.get()).isEqualTo(40);
        assertThat(seen).hasSize(40);
    }

    /** 하나가 끝나지 않아도 나머지 자리가 남은 일을 모두 한다. */
    @Test
    void aStuckItemHoldsOnlyItsOwnPlace() {
        CountDownLatch others = new CountDownLatch(39);
        AtomicInteger count = new AtomicInteger();
        calls.forEach(2, items, () -> false, item -> {
            if (item == 0) {
                await(others);
            } else {
                others.countDown();
            }
            count.incrementAndGet();
        });

        assertThat(count.get()).isEqualTo(40);
    }

    @Test
    void stopsStartingWhenExhaustedButFinishesTheStartedOnes() {
        AtomicInteger count = new AtomicInteger();
        calls.forEach(1, items, () -> count.get() >= 3, item -> count.incrementAndGet());

        assertThat(count.get()).isEqualTo(3);
    }

    @Test
    void anEmptyListStartsNoThread() {
        calls.forEach(4, List.of(), () -> false, item -> { });

        assertThat(alive()).isZero();
    }

    /** 앱 종료처럼 기다리는 스레드가 중단되면 나머지를 시작하지 않고 진행 중인 요청도 중단한다. */
    @Test
    void anInterruptCancelsTheRest() throws Exception {
        CountDownLatch started = new CountDownLatch(2);
        AtomicInteger count = new AtomicInteger();
        AtomicInteger interrupted = new AtomicInteger();
        boolean[] kept = {false};
        Thread caller = new Thread(() -> {
            calls.forEach(2, items, () -> false, item -> {
                count.incrementAndGet();
                started.countDown();
                try {
                    Thread.sleep(20_000);
                } catch (InterruptedException ex) {
                    interrupted.incrementAndGet();
                    Thread.currentThread().interrupt();
                }
            });
            kept[0] = Thread.currentThread().isInterrupted();
        });
        caller.start();
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
        caller.interrupt();
        caller.join(5_000);

        assertThat(caller.isAlive()).isFalse();
        assertThat(count.get()).isEqualTo(2);
        assertThat(interrupted.get()).isEqualTo(2);
        assertThat(kept[0]).as("중단 표시가 남아 검사도 멈춘다").isTrue();
    }

    /** 일의 예외는 호출자의 잘못이라 모두 끝난 뒤 그대로 던진다. */
    @Test
    void aFailureDoesNotSkipTheOthers() {
        AtomicInteger count = new AtomicInteger();
        assertThatThrownBy(() -> calls.forEach(2, items, () -> false, item -> {
            count.incrementAndGet();
            if (item == 0) {
                throw new IllegalStateException("boom");
            }
        })).isInstanceOf(IllegalStateException.class);

        assertThat(count.get()).isEqualTo(40);
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }
}
