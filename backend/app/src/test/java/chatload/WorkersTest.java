package chatload;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class WorkersTest {

    private final CountDownLatch never = new CountDownLatch(1);

    /** 중단 신호를 무시하는 작업. {@link #never}가 풀려야 끝난다. */
    private void stubborn() {
        while (never.getCount() > 0) {
            try {
                never.await();
            } catch (InterruptedException ignored) {
                // 일부러 무시한다
            }
        }
    }

    @Test
    void closingInterruptsWaitingTasksAndWaitsForThem() {
        Thread waiting;
        try (Workers workers = new Workers(5_000)) {
            waiting = workers.start("workers-test", never::await);
        }
        assertThat(waiting.isAlive()).isFalse();
    }

    @Test
    void closingAfterAFailureKeepsTheFailure() {
        try {
            assertThatThrownBy(() -> {
                try (Workers workers = new Workers(50)) {
                    workers.start("workers-test", this::stubborn);
                    throw new IllegalStateException("측정 실패");
                }
            }).hasMessage("측정 실패").satisfies(failure -> assertThat(failure.getSuppressed()).hasSize(1));
        } finally {
            never.countDown();
        }
    }

    /** 끝나지 않는 작업이 있어도 상한까지만 기다리고 남은 수를 알린다. */
    @Test
    void reportsTasksThatDoNotStopInTime() {
        try (Workers workers = new Workers(100)) {
            workers.start("workers-test", this::stubborn);
            workers.start("workers-test", never::await);
            long start = System.nanoTime();
            assertThat(workers.stop()).isEqualTo(1);
            assertThat(System.nanoTime() - start).isLessThan(TimeUnit.SECONDS.toNanos(5));
        } finally {
            never.countDown();
        }
    }
}
