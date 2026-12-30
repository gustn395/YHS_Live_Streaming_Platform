package com.yhs.livestreaming.recording.in;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** 대사 실행기(RC-T069). 회차를 중복해 실행하지 않는다. */
class RecordingReconcileRunnerTest {

    private RecordingReconcileRunner runner;

    @AfterEach
    void stop() {
        if (runner != null) {
            runner.stop();
        }
    }

    @Test
    void repeatsOnOneThreadEvenAfterFailuresAndDoubleStart() throws Exception {
        CountDownLatch rounds = new CountDownLatch(5);
        List<Thread> threads = new CopyOnWriteArrayList<>();
        runner = new RecordingReconcileRunner(() -> {
            threads.add(Thread.currentThread());
            rounds.countDown();
            throw new IllegalStateException("boom");
        }, () -> { }, Duration.ofMillis(10), true);
        runner.start();
        runner.start();
        assertThat(rounds.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(threads).as("이름은 실행기가 둘이어도 같다").containsOnly(threads.get(0))
                .allMatch(thread -> thread.getName().startsWith("recording-reconcile-"));
    }

    @Test
    void doesNotStartWithoutARecordingFolder() throws Exception {
        AtomicInteger rounds = new AtomicInteger();
        runner = new RecordingReconcileRunner(rounds::incrementAndGet, () -> { }, Duration.ofMillis(10), false);
        runner.start();
        Thread.sleep(100);
        assertThat(rounds).hasValue(0);
    }

    @Test
    void cancelsBeforeStopping() {
        AtomicBoolean cancelled = new AtomicBoolean();
        runner = new RecordingReconcileRunner(() -> { }, () -> cancelled.set(true), Duration.ofMinutes(1), true);
        runner.start();
        runner.stop();
        assertThat(cancelled).isTrue();
    }
}
