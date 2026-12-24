package com.yhs.livestreaming.chat.in.websocket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.yhs.livestreaming.chat.in.websocket.ChatSessionCloser.Reservation;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/** CH-T054 (4): 마감이 지난 연결의 종료를 전용 실행기에 맡긴다. 막힌 종료가 타이머를 붙잡거나 예약이 쌓이지 않는다(CH-D070 (4)). */
class ChatSessionCloserTest {

    private static final Duration SOON = Duration.ofMillis(20);

    private final ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
    private final CountDownLatch release = new CountDownLatch(1);
    private final List<String> closed = new CopyOnWriteArrayList<>();
    private ChatSessionCloser closer;

    @BeforeEach
    void setUp() {
        scheduler.setPoolSize(1);
        scheduler.setRemoveOnCancelPolicy(true);
        scheduler.initialize();
        closer = new ChatSessionCloser(scheduler, new ChatLimitWarnings(Clock.systemUTC()), 1, 1,
                Duration.ofMillis(5));
    }

    @AfterEach
    void tearDown() {
        release.countDown();
        closer.destroy();
        scheduler.shutdown();
    }

    @Test
    void closesOnceAfterTheDelayOutsideTheTimerThread() throws Exception {
        List<String> threads = new CopyOnWriteArrayList<>();
        long started = System.nanoTime();

        closer.reserve(Duration.ofMillis(100), () -> threads.add(Thread.currentThread().getName()));

        await(() -> !threads.isEmpty());
        assertThat(System.nanoTime() - started).isGreaterThanOrEqualTo(TimeUnit.MILLISECONDS.toNanos(95));
        Thread.sleep(100);
        assertThat(threads).hasSize(1).allMatch(name -> name.startsWith("chat-session-closer-"));
        assertThat(timers()).isZero();
    }

    @Test
    void cancelledTimerIsRemovedAndNeverCloses() throws Exception {
        Reservation reservation = closer.reserve(Duration.ofSeconds(1), () -> closed.add("a"));
        assertThat(timers()).isEqualTo(1);

        reservation.cancel();

        assertThat(timers()).isZero();
        Thread.sleep(1_200);
        assertThat(closed).isEmpty();
    }

    @Test
    void cancelledCloseIsRemovedFromTheExecutorQueue() throws Exception {
        occupyTheOnlyThread();
        Reservation queued = closer.reserve(SOON, () -> closed.add("queued"));
        await(() -> closer.waiting() == 1);

        queued.cancel();

        assertThat(closer.waiting()).isZero();
    }

    @Test
    void blockedCloseDoesNotHoldTheTimerThread() throws Exception {
        occupyTheOnlyThread();
        CountDownLatch timerRan = new CountDownLatch(1);

        scheduler.schedule(timerRan::countDown, scheduler.getClock().instant()); // 스레드가 하나뿐인 스케줄러

        assertThat(timerRan.await(1, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    void saturatedCloseIsRetriedWithOneTimerAndRunsWhenThereIsRoom() throws Exception {
        occupyTheOnlyThread();
        closer.reserve(SOON, () -> closed.add("queued"));
        await(() -> closer.waiting() == 1);
        closer.reserve(SOON, () -> closed.add("retried"));
        for (int i = 0; i < 20; i++) {
            Thread.sleep(5);
            assertThat(timers()).isLessThanOrEqualTo(1);
            assertThat(closer.waiting()).isEqualTo(1);
        }

        release.countDown();

        await(() -> closed.contains("retried"));
        assertThat(closed).containsExactly("queued", "retried");
        assertThat(timers()).isZero();
    }

    @Test
    void saturatedCloseGivesUpAfterTheRetryLimitAndLeavesNoTimer() throws Exception {
        occupyTheOnlyThread();
        closer.reserve(SOON, () -> closed.add("queued"));
        await(() -> closer.waiting() == 1);
        closer.reserve(SOON, () -> closed.add("given up"));
        await(() -> timers() == 1);

        await(this::idleTimer);
        release.countDown();

        await(() -> closed.contains("queued"));
        Thread.sleep(100);
        assertThat(closed).containsExactly("queued");
    }

    @Test
    void cancelDuringRetryStopsTheRetries() throws Exception {
        List<Runnable> timers = new ArrayList<>(); // 테스트가 직접 울린다
        List<ScheduledFuture<?>> futures = new ArrayList<>();
        TaskScheduler manual = mock(TaskScheduler.class);
        given(manual.getClock()).willReturn(Clock.systemUTC());
        willAnswer(call -> {
            timers.add(call.getArgument(0));
            futures.add(mock(ScheduledFuture.class));
            return futures.get(futures.size() - 1);
        }).given(manual).schedule(any(Runnable.class), any(Instant.class));
        ChatSessionCloser full = new ChatSessionCloser(manual, new ChatLimitWarnings(Clock.systemUTC()), 1, 1,
                Duration.ofMillis(5));
        try {
            full.reserve(SOON, this::awaitRelease);
            timers.get(0).run(); // 하나뿐인 스레드를 쓴다
            full.reserve(SOON, () -> closed.add("queued"));
            timers.get(1).run();
            assertThat(full.waiting()).as("가득 찬 대기열").isEqualTo(1);
            Reservation retrying = full.reserve(SOON, () -> closed.add("cancelled"));
            timers.get(2).run();
            assertThat(timers).as("거부된 뒤의 재예약").hasSize(4);
            Runnable retryTimer = timers.get(3);

            retrying.cancel();

            verify(futures.get(3)).cancel(false);
            release.countDown();
            await(() -> closed.contains("queued") && full.waiting() == 0); // 이제 여유가 있다
            retryTimer.run(); // 취소와 겹쳐 이미 울린 타이머
            assertThat(timers).as("취소 뒤 재예약").hasSize(4);
            full.reserve(SOON, () -> closed.add("last"));
            timers.get(4).run(); // 스레드가 하나라, 취소한 종료가 제출됐다면 이보다 먼저 실행된다
            await(() -> closed.contains("last"));
            assertThat(closed).containsExactly("queued", "last");
        } finally {
            full.destroy();
        }
    }

    private void occupyTheOnlyThread() throws InterruptedException {
        CountDownLatch started = new CountDownLatch(1);
        closer.reserve(Duration.ZERO, () -> {
            started.countDown();
            awaitRelease();
        });
        assertThat(started.await(5, TimeUnit.SECONDS)).as("종료 스레드 점유").isTrue();
    }

    private void awaitRelease() {
        try {
            release.await(30, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private int timers() {
        return scheduler.getScheduledThreadPoolExecutor().getQueue().size();
    }

    /** 재시도하는 동안에는 타이머가 큐에서 잠깐 빠지므로, 한동안 계속 비어 있어야 끝난 것으로 본다. */
    private boolean idleTimer() {
        for (int i = 0; i < 100; i++) {
            if (timers() > 0) {
                return false;
            }
            try {
                Thread.sleep(2);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
        return true;
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime()).as("대기 시간").isLessThan(limit);
            Thread.sleep(2);
        }
    }
}
