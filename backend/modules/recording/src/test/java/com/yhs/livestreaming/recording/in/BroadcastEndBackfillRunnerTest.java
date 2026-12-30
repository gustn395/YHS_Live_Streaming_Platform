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
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** 종료 시각 채우기의 재시도와 종료(RC-T081). */
class BroadcastEndBackfillRunnerTest {

    private final List<Thread> threads = new CopyOnWriteArrayList<>();
    private BroadcastEndBackfillRunner runner;

    @AfterEach
    void stop() {
        if (runner != null) {
            runner.stop();
        }
    }

    private void start(BooleanSupplier round, Runnable cancel, Duration wait) {
        runner = new BroadcastEndBackfillRunner(() -> {
            threads.add(Thread.currentThread());
            return round.getAsBoolean();
        }, cancel, wait, wait.multipliedBy(4), Duration.ofSeconds(1), BroadcastEndBackfillRunner::daemonThread);
        runner.start();
    }

    private static void awaitDeath(Thread thread) throws InterruptedException {
        thread.join(5000);
        assertThat(thread.isAlive()).as("스레드가 끝났다").isFalse();
    }

    @Test
    void runsOnceOnItsOwnDaemonThreadAndEndsAfterSuccess() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        start(() -> {
            done.countDown();
            return true;
        }, () -> { }, Duration.ofMillis(10));
        runner.start();

        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
        awaitDeath(threads.get(0));
        assertThat(threads).hasSize(1).allMatch(thread -> thread.isDaemon() && thread != Thread.currentThread());
    }

    /** 실패해도 기동을 막지 않고, 간격을 두 배씩 늘리되 정한 상한을 넘지 않는다. */
    @Test
    void retriesAfterAFailedRoundAndAnExceptionWithGrowingWaits() throws Exception {
        List<Long> times = new CopyOnWriteArrayList<>();
        CountDownLatch done = new CountDownLatch(1);
        start(() -> {
            times.add(System.nanoTime());
            if (times.size() == 1) {
                throw new IllegalStateException("boom");
            }
            if (times.size() == 5) {
                done.countDown();
                return true;
            }
            return false;
        }, () -> { }, Duration.ofMillis(50));

        assertThat(done.await(10, TimeUnit.SECONDS)).isTrue();
        awaitDeath(threads.get(0));
        assertThat(times).hasSize(5);
        long[] least = {50, 100, 200, 200};
        for (int i = 0; i < least.length; i++) {
            assertThat(TimeUnit.NANOSECONDS.toMillis(times.get(i + 1) - times.get(i))).as("%d번째 간격", i + 1)
                    .isGreaterThanOrEqualTo(least[i] - 1);
        }
    }

    /** 실행기가 {@code Error}를 삼키므로 잡지 않으면 로그도 재시도도 없이 끝난다. */
    @Test
    void retriesAfterAnError() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        AtomicInteger rounds = new AtomicInteger();
        start(() -> {
            if (rounds.incrementAndGet() == 1) {
                throw new OutOfMemoryError("test");
            }
            done.countDown();
            return true;
        }, () -> { }, Duration.ofMillis(10));

        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
    }

    /** 기동 이벤트에서 부르므로 예외가 나가면 Backend가 뜨지 못한다(RC-D081 (5)). */
    @Test
    void startupSurvivesWhenNoThreadCanBeCreated() {
        runner = new BroadcastEndBackfillRunner(() -> true, () -> { }, Duration.ofMillis(10), Duration.ofMillis(10),
                Duration.ofMillis(100), task -> {
            throw new OutOfMemoryError("unable to create native thread");
        });

        assertThatCode(runner::start).doesNotThrowAnyException();
    }

    /** 30분 뒤로 예약한 재시도가 종료를 붙잡지 않고, 종료한 뒤에 실행되지도 않는다. */
    @Test
    void stoppingDropsAWaitingRetryImmediately() throws Exception {
        CountDownLatch failed = new CountDownLatch(1);
        start(() -> {
            failed.countDown();
            return false;
        }, () -> { }, Duration.ofMinutes(30));
        assertThat(failed.await(5, TimeUnit.SECONDS)).isTrue();

        long started = System.nanoTime();
        runner.stop();

        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofMillis(900));
        awaitDeath(threads.get(0));
        assertThat(threads).hasSize(1);
    }

    @Test
    void stoppingTellsTheRunningRoundFirstAndDoesNotScheduleAnotherOne() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch cancelled = new CountDownLatch(1);
        AtomicBoolean interrupted = new AtomicBoolean();
        AtomicInteger rounds = new AtomicInteger();
        start(() -> {
            rounds.incrementAndGet();
            entered.countDown();
            try {
                cancelled.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                interrupted.set(true);
            }
            return false;
        }, cancelled::countDown, Duration.ofMillis(1));
        assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();

        runner.stop();

        awaitDeath(threads.get(0));
        assertThat(interrupted).as("저장 중인 DB 작업을 끊지 않는다").isFalse();
        assertThat(rounds).hasValue(1);
    }

    @Test
    void doesNotHoldTheShutdownForAStuckRound() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch never = new CountDownLatch(1);
        start(() -> {
            entered.countDown();
            try {
                never.await();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
            return true;
        }, () -> { }, Duration.ofMillis(1));
        assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();

        long started = System.nanoTime();
        runner.stop();

        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(3));
        never.countDown();
    }

    @Test
    void doesNotStartAfterStop() throws Exception {
        runner = new BroadcastEndBackfillRunner(() -> {
            threads.add(Thread.currentThread());
            return true;
        }, () -> { }, Duration.ofMillis(1), Duration.ofMillis(1), Duration.ofSeconds(1),
                BroadcastEndBackfillRunner::daemonThread);
        runner.stop();
        runner.start();
        Thread.sleep(100);
        assertThat(threads).isEmpty();
    }
}
