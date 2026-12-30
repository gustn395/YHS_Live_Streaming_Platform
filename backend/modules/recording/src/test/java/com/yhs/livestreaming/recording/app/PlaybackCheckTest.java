package com.yhs.livestreaming.recording.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.yhs.livestreaming.global.error.BusinessException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** 객체 확인의 동시 실행 제한(RC-T082). 한도를 정확히 다시 쓸 수 있는지로 자리의 누수와 중복 반환을 함께 본다. */
@Timeout(60)
class PlaybackCheckTest {

    private static final int LIMIT = 2;

    private final AtomicInteger running = new AtomicInteger();
    private final AtomicInteger peak = new AtomicInteger();
    private final AtomicInteger calls = new AtomicInteger();
    private volatile Predicate<String> answer = key -> true;
    private final PlaybackCheck check = check(Duration.ofSeconds(20));
    private PlaybackCheck other;

    private PlaybackCheck check(Duration timeout) {
        return check(timeout, PlaybackCheck.daemonThreads());
    }

    private PlaybackCheck check(Duration timeout, ThreadFactory threads) {
        return new PlaybackCheck(new PlaybackStorage() {
            @Override
            public boolean isConfigured() {
                return true;
            }

            @Override
            public boolean exists(String key) {
                calls.incrementAndGet();
                peak.accumulateAndGet(running.incrementAndGet(), Math::max);
                try {
                    return answer.test(key);
                } finally {
                    running.decrementAndGet();
                }
            }

            @Override
            public PlaybackUrl sign(String key, Duration validFor) {
                throw new UnsupportedOperationException();
            }
        }, LIMIT, timeout, threads);
    }

    /** 스레드를 만들지 못한 요청도 자리를 돌려준다. */
    @Test
    void returnsTheSlotWhenNoThreadCanBeCreated() {
        ThreadFactory threads = PlaybackCheck.daemonThreads();
        AtomicInteger failures = new AtomicInteger(LIMIT);
        other = check(Duration.ofSeconds(20), task -> {
            if (failures.getAndDecrement() > 0) {
                throw new OutOfMemoryError("unable to create native thread");
            }
            return threads.newThread(task);
        });
        for (int i = 0; i < LIMIT; i++) {
            assertThat(catchThrowableOfType(OutOfMemoryError.class, () -> other.exists("a"))).isNotNull();
        }

        assertThat(other.freeSlots()).isEqualTo(LIMIT);
        assertThat(other.exists("a")).isTrue();
    }

    @AfterEach
    void close() {
        check.close();
        if (other != null) {
            other.close();
        }
    }

    private static RecordingErrorCode codeOf(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        BusinessException ex = catchThrowableOfType(BusinessException.class, call);
        assertThat(ex).as("거부됐다").isNotNull();
        return (RecordingErrorCode) ex.errorCode();
    }

    private static boolean await(CountDownLatch latch) {
        try {
            return latch.await(30, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            throw new IllegalStateException(ex);
        }
    }

    /** 정확히 LIMIT개가 함께 들어가고 하나 더는 거부되는지 본다. */
    private void assertExactlyTheLimitIsFree(PlaybackCheck target) throws Exception {
        CountDownLatch entered = new CountDownLatch(LIMIT);
        CountDownLatch release = new CountDownLatch(1);
        answer = key -> {
            entered.countDown();
            return await(release);
        };
        ExecutorService requests = Executors.newFixedThreadPool(LIMIT);
        try {
            List<Future<Boolean>> held = new ArrayList<>();
            for (int i = 0; i < LIMIT; i++) {
                held.add(requests.submit(() -> target.exists("held")));
            }
            assertThat(entered.await(10, TimeUnit.SECONDS)).as("한도만큼 들어간다(누수 없음)").isTrue();
            int before = calls.get();
            long started = System.nanoTime();
            assertThat(codeOf(() -> target.exists("extra"))).isEqualTo(RecordingErrorCode.PLAYBACK_BUSY);
            assertThat(Duration.ofNanos(System.nanoTime() - started)).as("기다리지 않는다").isLessThan(Duration.ofSeconds(1));
            assertThat(calls).as("한도를 넘는 요청은 Storage를 부르지 않는다(중복 반환 없음)").hasValue(before);
            release.countDown();
            for (Future<Boolean> each : held) {
                each.get(10, TimeUnit.SECONDS);
            }
        } finally {
            release.countDown();
            requests.shutdownNow();
        }
    }

    @Test
    void returnsTheAnswerAndFreesTheSlotOnce() throws Exception {
        for (int i = 0; i < 50; i++) {
            boolean present = i % 2 == 0;
            answer = key -> present;
            assertThat(check.exists("a")).isEqualTo(present);
        }
        assertExactlyTheLimitIsFree(check);
    }

    @Test
    void anyFailureIsUnavailableAndFreesTheSlotOnce() throws Exception {
        for (RuntimeException failure : List.of(new PlaybackStorageException("x"), new IllegalStateException("y"))) {
            answer = key -> {
                throw failure;
            };
            for (int i = 0; i < 10; i++) {
                assertThat(codeOf(() -> check.exists("a"))).isEqualTo(RecordingErrorCode.STORAGE_UNAVAILABLE);
            }
        }
        answer = key -> {
            throw new StackOverflowError();
        };
        assertThat(codeOf(() -> check.exists("a"))).isEqualTo(RecordingErrorCode.STORAGE_UNAVAILABLE);
        assertExactlyTheLimitIsFree(check);
    }

    /** 요청은 먼저 끝나도 실제 호출이 남아 있으면 자리를 돌려주지 않는다. */
    @Test
    void aTimedOutCallKeepsItsSlotUntilItReallyEnds() throws Exception {
        other = check(Duration.ofMillis(200));
        CountDownLatch release = new CountDownLatch(1);
        answer = key -> await(release);

        long started = System.nanoTime();
        for (int i = 0; i < LIMIT; i++) {
            assertThat(codeOf(() -> other.exists("slow"))).isEqualTo(RecordingErrorCode.STORAGE_UNAVAILABLE);
        }
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(5));
        assertThat(running).as("호출은 아직 진행 중이다").hasValue(LIMIT);
        assertThat(codeOf(() -> other.exists("next"))).isEqualTo(RecordingErrorCode.PLAYBACK_BUSY);

        release.countDown();
        awaitFree(other);
        assertThat(running).hasValue(0);
        answer = key -> true;
        assertThat(other.exists("again")).as("끝난 뒤에는 다시 쓸 수 있다").isTrue();
        assertThat(other.freeSlots()).isEqualTo(LIMIT);
    }

    /** 시간 초과 뒤 끝난 호출이 자리를 두 번 돌려주면 한도보다 많이 들어간다. */
    @Test
    void aLateEndFreesExactlyOneSlotEach() throws Exception {
        other = check(Duration.ofMillis(300));
        CountDownLatch release = new CountDownLatch(1);
        answer = key -> await(release);
        assertThat(codeOf(() -> other.exists("slow"))).isEqualTo(RecordingErrorCode.STORAGE_UNAVAILABLE);
        release.countDown();
        awaitFree(other);
        Thread.sleep(100); // 두 번째 반환이 있다면 이때까지 온다

        assertThat(other.freeSlots()).isEqualTo(LIMIT);
    }

    private static void awaitFree(PlaybackCheck target) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (target.freeSlots() < LIMIT && System.nanoTime() - deadline < 0) {
            Thread.sleep(5);
        }
    }

    @Test
    void neverExceedsTheLimitUnderContention() throws Exception {
        answer = key -> {
            try {
                Thread.sleep(1);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
            if (key.endsWith("3")) {
                throw new PlaybackStorageException("x");
            }
            return true;
        };
        ExecutorService requests = Executors.newFixedThreadPool(16);
        try {
            List<Future<RecordingErrorCode>> results = new ArrayList<>();
            for (int i = 0; i < 2000; i++) {
                String key = "k" + i;
                results.add(requests.submit(() -> {
                    try {
                        check.exists(key);
                        return null;
                    } catch (BusinessException ex) {
                        return (RecordingErrorCode) ex.errorCode();
                    }
                }));
            }
            for (Future<RecordingErrorCode> each : results) {
                assertThat(each.get(30, TimeUnit.SECONDS)).isIn(null, RecordingErrorCode.PLAYBACK_BUSY,
                        RecordingErrorCode.STORAGE_UNAVAILABLE);
            }
        } finally {
            requests.shutdownNow();
        }
        assertThat(peak.get()).isLessThanOrEqualTo(LIMIT);
        awaitFree(check);
        assertExactlyTheLimitIsFree(check);
    }

    @Test
    void anInterruptedRequestIsUnavailableAndKeepsTheInterrupt() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        answer = key -> await(release);
        Thread.currentThread().interrupt();
        assertThat(codeOf(() -> check.exists("a"))).isEqualTo(RecordingErrorCode.STORAGE_UNAVAILABLE);
        assertThat(Thread.interrupted()).isTrue();
        release.countDown();
        awaitFree(check);
        assertExactlyTheLimitIsFree(check);
    }

    @Test
    void refusesAfterCloseWithoutLosingASlot() {
        check.close();
        assertThat(codeOf(() -> check.exists("a"))).isEqualTo(RecordingErrorCode.STORAGE_UNAVAILABLE);
        assertThat(check.freeSlots()).isEqualTo(LIMIT);
        assertThat(calls).hasValue(0);
    }

    @Test
    void rejectsALimitBelowOne() {
        assertThat(new PlaybackProperties(null).maxConcurrentChecks()).isEqualTo(16);
        assertThatThrownBy(() -> new PlaybackProperties(0)).isInstanceOf(IllegalArgumentException.class);
    }
}
