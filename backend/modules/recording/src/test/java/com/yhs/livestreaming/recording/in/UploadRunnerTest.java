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

/** 업로드 실행기(RC-T063). 한 스레드라 업로드와 미완료 정리가 겹치지 않는다(RC-D056 (1)). */
class UploadRunnerTest {

    private UploadRunner runner;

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
        runner = new UploadRunner(() -> {
            overlapped.compareAndSet(false, !busy.compareAndSet(false, true));
            threads.add(Thread.currentThread().getName());
            rounds.countDown();
            busy.set(false);
            throw new IllegalStateException("boom");
        }, () -> { }, Duration.ofMillis(10), 5);
        runner.start();
        runner.start();

        assertThat(rounds.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(threads).containsOnly(threads.get(0)).allMatch(name -> name.startsWith("recording-upload-"));
        assertThat(overlapped).isFalse();
    }

    @Test
    void doesNotRunAfterStop() throws Exception {
        AtomicInteger rounds = new AtomicInteger();
        runner = new UploadRunner(rounds::incrementAndGet, () -> { }, Duration.ofMillis(10), 5);
        runner.start();
        runner.stop();
        int stopped = rounds.get();
        Thread.sleep(100);
        assertThat(rounds).hasValue(stopped);
    }

    /** 종료할 때 진행 중인 작업에 먼저 알려야 남은 업로드를 기다리지 않는다. */
    @Test
    void cancelsTheRunningWorkBeforeWaiting() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch cancelled = new CountDownLatch(1);
        AtomicBoolean finished = new AtomicBoolean();
        runner = new UploadRunner(() -> {
            entered.countDown();
            try {
                finished.set(cancelled.await(5, TimeUnit.SECONDS));
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        }, cancelled::countDown, Duration.ofMinutes(1), 5);
        runner.start();
        assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
        runner.stop();
        assertThat(finished).isTrue();
    }

    /** Storage가 답하지 않는 요청이 남아도 정한 시간만 기다리고, 그 스레드가 JVM 종료를 막지 않는다. */
    @Test
    void doesNotHoldTheShutdownForAnUnansweredRequest() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch never = new CountDownLatch(1);
        AtomicBoolean daemon = new AtomicBoolean();
        runner = new UploadRunner(() -> {
            daemon.set(Thread.currentThread().isDaemon());
            entered.countDown();
            try {
                never.await();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        }, () -> { }, Duration.ofMinutes(1), 1);
        runner.start();
        assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
        long started = System.nanoTime();
        runner.stop();
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(4));
        assertThat(daemon).isTrue();
        never.countDown();
    }
}
