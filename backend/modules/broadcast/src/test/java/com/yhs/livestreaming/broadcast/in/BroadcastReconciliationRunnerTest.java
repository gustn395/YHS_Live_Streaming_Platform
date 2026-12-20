package com.yhs.livestreaming.broadcast.in;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.broadcast.app.BroadcastReconciliationService;
import com.yhs.livestreaming.broadcast.app.ReconciliationRun;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * BC-T069: LIVE 대사는 broadcast 전용 단일 스레드에서 fixed delay로 돈다(BC-D064 (4)). 기동 이벤트 스레드는 작업 등록만 하고 기다리지
 * 않으며, 작업 예외 뒤에도 다음 실행이 이어지고, 대상이 끝나면 멈추며, 앱 종료 때 실행기를 정리한다. 설정으로 끈다.
 */
class BroadcastReconciliationRunnerTest {

    private static final Duration FAST = Duration.ofMillis(10);

    private final List<BroadcastReconciliationRunner> started = new CopyOnWriteArrayList<>();

    @AfterEach
    void stopAll() {
        started.forEach(BroadcastReconciliationRunner::stop);
    }

    private BroadcastReconciliationRunner runner(Optional<ReconciliationRun> run) {
        BroadcastReconciliationRunner runner = new BroadcastReconciliationRunner(service(run), FAST);
        started.add(runner);
        return runner;
    }

    private static BroadcastReconciliationService service(Optional<ReconciliationRun> run) {
        return new BroadcastReconciliationService(null, null, null, null) {
            @Override
            public Optional<ReconciliationRun> start() {
                return run;
            }
        };
    }

    @Test
    void runnerExistsByDefaultAndIsOffWhenDisabled() {
        ApplicationContextRunner context = new ApplicationContextRunner()
                .withUserConfiguration(ServiceConfig.class, BroadcastReconciliationRunner.class);
        context.run(c -> assertThat(c).hasSingleBean(BroadcastReconciliationRunner.class));
        context.withPropertyValues("broadcast.reconciliation.enabled=false")
                .run(c -> assertThat(c).doesNotHaveBean(BroadcastReconciliationRunner.class));
    }

    @Test
    void stepsRunOnDedicatedThreadWhileStartReturnsImmediately() throws Exception {
        CountDownLatch stepEntered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        List<String> threads = new CopyOnWriteArrayList<>();
        ReconciliationRun blocking = new ReconciliationRun() {
            @Override
            public void step() {
                threads.add(Thread.currentThread().getName());
                stepEntered.countDown();
                try {
                    release.await(10, TimeUnit.SECONDS); // 외부 포트 지연을 흉내 낸다
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            }

            @Override
            public boolean isFinished() {
                return false;
            }
        };

        runner(Optional.of(blocking)).start(); // 작업이 막혀도 기동 이벤트 스레드는 바로 돌아온다

        assertThat(stepEntered.await(5, TimeUnit.SECONDS)).isTrue();
        release.countDown();
        assertThat(threads).first().asString().startsWith("broadcast-reconcile-")
                .isNotEqualTo(Thread.currentThread().getName());
    }

    @Test
    void exceptionInStepDoesNotStopLaterStepsAndFinishedRunStops() throws Exception {
        AtomicInteger steps = new AtomicInteger();
        AtomicInteger finishedChecks = new AtomicInteger();
        CountDownLatch thirdStep = new CountDownLatch(3);
        ReconciliationRun flaky = new ReconciliationRun() {
            @Override
            public void step() {
                steps.incrementAndGet();
                thirdStep.countDown();
                if (steps.get() == 1) {
                    throw new IllegalStateException("조회 실패");
                }
            }

            @Override
            public boolean isFinished() {
                finishedChecks.incrementAndGet();
                return steps.get() >= 3;
            }
        };

        runner(Optional.of(flaky)).start();

        assertThat(thirdStep.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(steps.get()).isEqualTo(3); // 첫 단계 예외 뒤에도 이어서 실행
        // 끝난 뒤 예약 작업이 취소돼 더는 실행되지 않는다. 취소가 없으면 10ms마다 완료 확인이 계속 불린다
        // (완료 뒤에는 step을 부르지 않으므로 step 횟수만으로는 취소를 확인할 수 없다).
        awaitStable(finishedChecks);
        int checksAfterCancel = finishedChecks.get();
        Thread.sleep(200);
        assertThat(finishedChecks.get()).isEqualTo(checksAfterCancel);
        assertThat(steps).hasValue(3);
    }

    /** 값이 100ms 동안 바뀌지 않을 때까지(최대 5초) 기다린다. */
    private static void awaitStable(AtomicInteger counter) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        int previous = -1;
        while (counter.get() != previous && System.nanoTime() < deadline) {
            previous = counter.get();
            Thread.sleep(100);
        }
    }

    @Test
    void withoutRunNoExecutorThreadIsCreated() throws Exception {
        awaitNoReconcileThreads(); // 앞 테스트의 실행기가 끝날 때까지

        runner(Optional.empty()).start();

        Thread.sleep(100);
        assertThat(reconcileThreads()).isZero();
    }

    @Test
    void stopShutsDownTheDedicatedExecutor() throws Exception {
        CountDownLatch firstStep = new CountDownLatch(1);
        BroadcastReconciliationRunner runner = runner(Optional.of(new ReconciliationRun() {
            @Override
            public void step() {
                firstStep.countDown();
            }

            @Override
            public boolean isFinished() {
                return false;
            }
        }));
        runner.start();
        assertThat(firstStep.await(5, TimeUnit.SECONDS)).isTrue();

        runner.stop();

        awaitNoReconcileThreads();
        assertThat(reconcileThreads()).isZero();
    }

    private static void awaitNoReconcileThreads() throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (reconcileThreads() > 0 && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
    }

    private static long reconcileThreads() {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(thread -> thread.isAlive() && thread.getName().startsWith("broadcast-reconcile-")).count();
    }

    /**
     * RF-02 F08: 앱 종료 때 진행 중인 대사 한 번이 끝날 때까지(최대 5초) 기다린다. streaming·chat 실행기와 같은 종료 대기라, 뒤이어 닫히는
     * DB 연결을 진행 중인 작업이 쓰지 않는다.
     */
    @Test
    void stopWaitsForTheRunningStepToFinish() throws Exception {
        CountDownLatch stepEntered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger finished = new AtomicInteger();
        ReconciliationRun held = new ReconciliationRun() {
            @Override
            public void step() {
                stepEntered.countDown();
                awaitIgnoringInterrupts(release); // 종료 요청(인터럽트)에 반응하지 않는 진행 중 작업(외부 호출 지연)을 흉내 낸다
                finished.incrementAndGet();
            }

            @Override
            public boolean isFinished() {
                return finished.get() > 0; // 첫 실행 한 번만 센다
            }
        };
        BroadcastReconciliationRunner runner = runner(Optional.of(held));
        runner.start();
        assertThat(stepEntered.await(5, TimeUnit.SECONDS)).isTrue();

        CountDownLatch stopperStarted = new CountDownLatch(1);
        Thread stopper = new Thread(() -> {
            stopperStarted.countDown();
            runner.stop();
        }, "reconcile-stopper");
        try {
            stopper.start();
            assertThat(stopperStarted.await(5, TimeUnit.SECONDS)).isTrue();
            // 시작 전·반환 뒤를 대기 중으로 보지 않는다: 종료 대기(awaitTermination)의 시간 제한 대기에 들어간 것을 본다
            assertThat(awaitState(stopper, Thread.State.TIMED_WAITING))
                    .as("작업이 해제되기 전에는 stop()이 돌아오지 않고 종료를 기다린다").isTrue();
            assertThat(finished.get()).isZero();

            release.countDown();
            stopper.join(TimeUnit.SECONDS.toMillis(5));

            assertThat(stopper.isAlive()).as("작업이 끝나면 stop()이 돌아온다").isFalse();
            assertThat(finished.get()).as("stop()은 진행 중인 작업이 끝난 뒤 돌아온다").isEqualTo(1);
        } finally {
            release.countDown();
            stopper.join(TimeUnit.SECONDS.toMillis(5));
        }
    }

    private static void awaitIgnoringInterrupts(CountDownLatch latch) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        boolean interrupted = false;
        try {
            while (latch.getCount() > 0 && System.nanoTime() < deadline) {
                try {
                    latch.await(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
                } catch (InterruptedException ex) {
                    interrupted = true;
                }
            }
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static boolean awaitState(Thread thread, Thread.State state) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            Thread.State current = thread.getState();
            if (current == state) {
                return true;
            }
            if (current == Thread.State.TERMINATED) {
                return false;
            }
            Thread.sleep(5);
        }
        return false;
    }

    @Configuration(proxyBeanMethods = false)
    static class ServiceConfig {
        @Bean
        BroadcastReconciliationService broadcastReconciliationService() {
            return service(Optional.empty());
        }
    }
}
