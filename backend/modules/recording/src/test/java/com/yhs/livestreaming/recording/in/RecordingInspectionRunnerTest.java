package com.yhs.livestreaming.recording.in;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** 주기 검사 실행(RC-D031 (4)): 전용 단일 스레드, 겹침 없음, 예외 뒤 계속, 이벤트가 몰려도 앞당긴 검사는 하나만 쌓인다. */
class RecordingInspectionRunnerTest {

    private RecordingInspectionRunner runner;

    @AfterEach
    void stop() {
        if (runner != null) {
            runner.stop();
        }
    }

    private void start(Runnable tick, Runnable inspect, Duration interval) {
        runner = new RecordingInspectionRunner(tick, inspect, interval);
        runner.start();
    }

    @Test
    void ticksImmediatelyAndRepeatsOnOneThreadAfterExceptions() throws Exception {
        CountDownLatch ticks = new CountDownLatch(3);
        List<String> threads = new CopyOnWriteArrayList<>();
        start(() -> {
            threads.add(Thread.currentThread().getName());
            ticks.countDown();
            throw new IllegalStateException("boom");
        }, () -> { }, Duration.ofMillis(10));

        assertThat(ticks.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(threads).allMatch(name -> name.startsWith("recording-inspect-")).containsOnly(threads.get(0));
    }

    @Test
    void burstOfWakesRunsOnceMoreAndNeverOverlapsATick() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch inspected = new CountDownLatch(1);
        AtomicBoolean ticking = new AtomicBoolean();
        AtomicBoolean overlapped = new AtomicBoolean();
        AtomicInteger inspections = new AtomicInteger();
        start(() -> {
            ticking.set(true);
            entered.countDown();
            await(release);
            ticking.set(false);
        }, () -> {
            overlapped.compareAndSet(false, ticking.get());
            inspections.incrementAndGet();
            inspected.countDown();
        }, Duration.ofMinutes(1));
        assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();

        for (int i = 0; i < 1_000; i++) {
            runner.wake();
        }
        release.countDown();

        assertThat(inspected.await(5, TimeUnit.SECONDS)).isTrue();
        runner.stop();
        assertThat(inspections).hasValue(1);
        assertThat(overlapped).isFalse();
    }

    @Test
    void wakeAfterAFinishedInspectionRunsAgain() throws Exception {
        CountDownLatch twice = new CountDownLatch(2);
        AtomicInteger seen = new AtomicInteger();
        start(() -> { }, () -> {
            seen.incrementAndGet();
            twice.countDown();
        }, Duration.ofMinutes(1));

        runner.wake();
        for (int i = 0; i < 500 && seen.get() == 0; i++) {
            Thread.sleep(10);
        }
        runner.wake();

        assertThat(twice.await(5, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    void wakeBeforeStartOrAfterStopIsIgnored() {
        runner = new RecordingInspectionRunner(() -> { }, () -> { }, Duration.ofMinutes(1));
        assertThatCode(runner::wake).doesNotThrowAnyException();
        runner.start();
        runner.stop();
        assertThatCode(runner::wake).doesNotThrowAnyException();
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }
}
