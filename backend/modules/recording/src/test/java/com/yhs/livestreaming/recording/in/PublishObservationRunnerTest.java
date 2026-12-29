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

/** 송출 관찰 실행기(RC-T056). 녹화 검사와 다른 스레드에서 돌아 서로 막지 않는다(RC-D046 (8)). */
class PublishObservationRunnerTest {

    private PublishObservationRunner runner;

    @AfterEach
    void stop() {
        if (runner != null) {
            runner.stop();
        }
    }

    @Test
    void repeatsOnItsOwnThreadWithoutOverlapEvenAfterFailuresAndDoubleStart() throws Exception {
        CountDownLatch rounds = new CountDownLatch(5);
        List<String> threads = new CopyOnWriteArrayList<>();
        AtomicBoolean busy = new AtomicBoolean();
        AtomicBoolean overlapped = new AtomicBoolean();
        runner = new PublishObservationRunner(() -> {
            overlapped.compareAndSet(false, !busy.compareAndSet(false, true));
            threads.add(Thread.currentThread().getName());
            rounds.countDown();
            busy.set(false);
            throw new IllegalStateException("boom");
        }, Duration.ofMillis(10));
        runner.start();
        runner.start();

        assertThat(rounds.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(threads).containsOnly(threads.get(0)).allMatch(name -> name.startsWith("recording-observe-"));
        assertThat(overlapped).isFalse();
    }

    @Test
    void doesNotRunAfterStop() throws Exception {
        AtomicInteger rounds = new AtomicInteger();
        runner = new PublishObservationRunner(rounds::incrementAndGet, Duration.ofMillis(10));
        runner.start();
        runner.stop();
        int stopped = rounds.get();
        Thread.sleep(100);
        assertThat(rounds).hasValue(stopped);
    }
}
