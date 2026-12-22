package com.yhs.livestreaming.global;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.scheduling.TaskScheduler;
import testsupport.AppIntegrationTest;

/**
 * RF-04 공용 스케줄러 스레드 수(RF-D025, R3 Q3). 운영 설정 그대로의 공용 {@code taskScheduler}에서
 * <ul>
 *   <li>서로 다른 예약 작업은 병렬로 돈다: 한 작업(예: 대기 회원 정리)이 오래 걸려도 다른 작업(예: 방송 자동 종료)이 기다리지 않는다.</li>
 *   <li>같은 fixed-delay 작업은 스레드가 늘어도 자기 자신과 겹쳐 돌지 않는다(앞 실행이 끝난 뒤 지연을 센다).</li>
 * </ul>
 */
@SpringBootTest
@AppIntegrationTest
class SharedTaskSchedulerIntegrationTest {

    @Autowired
    @Qualifier("taskScheduler")
    private TaskScheduler scheduler;

    @Test
    void 한_예약_작업이_오래_걸리는_동안_다른_예약_작업이_기다리지_않고_돈다() throws Exception {
        CountDownLatch longStarted = new CountDownLatch(1);
        CountDownLatch releaseLong = new CountDownLatch(1);
        CountDownLatch otherRan = new CountDownLatch(1);
        scheduler.schedule(() -> {
            longStarted.countDown();
            await(releaseLong, 10);
        }, Instant.now());
        try {
            assertThat(longStarted.await(5, TimeUnit.SECONDS)).isTrue();
            scheduler.schedule(otherRan::countDown, Instant.now());

            assertThat(otherRan.await(2, TimeUnit.SECONDS)).as("긴 작업이 끝나기 전에 다른 작업이 실행돼야 한다").isTrue();
        } finally {
            releaseLong.countDown();
        }
    }

    @Test
    void 같은_fixed_delay_작업은_스레드가_여럿이어도_겹쳐_돌지_않는다() throws Exception {
        AtomicInteger running = new AtomicInteger();
        AtomicInteger maxRunning = new AtomicInteger();
        AtomicInteger runs = new AtomicInteger();
        ScheduledFuture<?> task = scheduler.scheduleWithFixedDelay(() -> {
            maxRunning.accumulateAndGet(running.incrementAndGet(), Math::max);
            sleep(150);
            running.decrementAndGet();
            runs.incrementAndGet();
        }, Duration.ofMillis(10));
        try {
            Instant limit = Instant.now().plusSeconds(5);
            while (runs.get() < 5 && Instant.now().isBefore(limit)) {
                Thread.sleep(50);
            }
        } finally {
            task.cancel(false);
        }

        assertThat(runs.get()).isGreaterThanOrEqualTo(5);
        assertThat(maxRunning.get()).isEqualTo(1);
    }

    private static void await(CountDownLatch latch, int seconds) {
        try {
            latch.await(seconds, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }
}
