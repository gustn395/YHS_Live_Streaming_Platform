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

/** 후처리 실행기(RC-T017). 한 스레드라 동시에 하나만 처리한다(RC-D045 (1)). */
class PostprocessRunnerTest {

    private PostprocessRunner runner;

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
        runner = new PostprocessRunner(() -> {
            overlapped.compareAndSet(false, !busy.compareAndSet(false, true));
            threads.add(Thread.currentThread().getName());
            rounds.countDown();
            busy.set(false);
            throw new IllegalStateException("boom");
        }, () -> { }, Duration.ofMillis(10));
        runner.start();
        runner.start();

        assertThat(rounds.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(threads).containsOnly(threads.get(0)).allMatch(name -> name.startsWith("recording-postprocess-"));
        assertThat(overlapped).isFalse();
    }

    @Test
    void doesNotRunAfterStop() throws Exception {
        AtomicInteger rounds = new AtomicInteger();
        runner = new PostprocessRunner(rounds::incrementAndGet, () -> { }, Duration.ofMillis(10));
        runner.start();
        runner.stop();
        int stopped = rounds.get();
        Thread.sleep(100);
        assertThat(rounds).hasValue(stopped);
    }

    /** 종료할 때 진행 중인 작업에 먼저 알려야 남은 병합을 기다리지 않는다. */
    @Test
    void cancelsTheRunningWorkBeforeWaiting() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch cancelled = new CountDownLatch(1);
        AtomicBoolean finished = new AtomicBoolean();
        runner = new PostprocessRunner(() -> {
            entered.countDown();
            try {
                finished.set(cancelled.await(5, TimeUnit.SECONDS));
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        }, cancelled::countDown, Duration.ofMinutes(1));
        runner.start();
        assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
        runner.stop();
        assertThat(finished).isTrue();
    }
}
