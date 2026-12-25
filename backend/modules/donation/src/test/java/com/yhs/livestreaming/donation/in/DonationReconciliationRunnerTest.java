package com.yhs.livestreaming.donation.in;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import com.yhs.livestreaming.donation.app.DonationReconciliationProperties;
import com.yhs.livestreaming.donation.app.DonationReconciliationService;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** DN-T051: 대사는 전용 스레드 하나에서 겹치지 않고 돌고, 예외 뒤에도 이어지며, 설정으로 끈다(DN-D031 (1)). */
class DonationReconciliationRunnerTest {

    private static final DonationReconciliationProperties FAST =
            new DonationReconciliationProperties(Duration.ofMillis(10), null, null);

    private final List<DonationReconciliationRunner> started = new CopyOnWriteArrayList<>();

    @AfterEach
    void stopAll() {
        started.forEach(DonationReconciliationRunner::stop);
    }

    private static DonationReconciliationService service(Runnable cycle) {
        DonationReconciliationService service = mock(DonationReconciliationService.class);
        doAnswer(call -> {
            cycle.run();
            return null;
        }).when(service).reconcile();
        return service;
    }

    private DonationReconciliationRunner start(Runnable cycle) {
        DonationReconciliationRunner runner = new DonationReconciliationRunner(service(cycle), FAST);
        started.add(runner);
        runner.start();
        return runner;
    }

    private static ApplicationContextRunner context(Runnable cycle) {
        return new ApplicationContextRunner()
                .withBean(DonationReconciliationService.class, () -> service(cycle))
                .withPropertyValues("donation.reconciliation.interval=10ms")
                .withUserConfiguration(DonationReconciliationRunner.class);
    }

    @Test
    void runnerExistsByDefaultAndIsOffWhenDisabled() {
        context(() -> { }).run(c -> assertThat(c).hasSingleBean(DonationReconciliationRunner.class));
        context(() -> { }).withPropertyValues("donation.reconciliation.enabled=false")
                .run(c -> assertThat(c).doesNotHaveBean(DonationReconciliationRunner.class));
    }

    @Test
    void cyclesRepeatOnOneDedicatedThreadEvenAfterAnException() throws Exception {
        CountDownLatch cycles = new CountDownLatch(3);
        List<String> threads = new CopyOnWriteArrayList<>();

        start(() -> {
            threads.add(Thread.currentThread().getName());
            cycles.countDown();
            throw new IllegalStateException("boom");
        });

        assertThat(cycles.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(threads).allMatch(name -> name.startsWith("donation-reconcile-")).containsOnly(threads.get(0));
    }

    @Test
    void cyclesDoNotOverlap() throws Exception {
        AtomicInteger running = new AtomicInteger();
        AtomicInteger maxRunning = new AtomicInteger();
        CountDownLatch cycles = new CountDownLatch(3);

        DonationReconciliationRunner runner = start(() -> {
            maxRunning.accumulateAndGet(running.incrementAndGet(), Math::max);
            try {
                Thread.sleep(50);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
            running.decrementAndGet();
            cycles.countDown();
        });
        runner.start(); // 이벤트가 다시 와도 하나만 돈다

        assertThat(cycles.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(maxRunning).hasValue(1);
    }

    @Test
    void contextStartsTheThreadAndInterruptsItOnClose() {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch exited = new CountDownLatch(1);
        AtomicBoolean interrupted = new AtomicBoolean();

        context(() -> {
            entered.countDown();
            try {
                Thread.sleep(60_000);
            } catch (InterruptedException ex) {
                interrupted.set(true);
                Thread.currentThread().interrupt();
            } finally {
                exited.countDown();
            }
        }).run(context -> {
            assertThat(entered.getCount()).as("준비되기 전에는 돌지 않는다").isOne();
            context.publishEvent(new ApplicationReadyEvent(new SpringApplication(), new String[0],
                    context.getSourceApplicationContext(), Duration.ZERO));
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
        });

        assertThat(exited.getCount()).isZero();
        assertThat(interrupted).isTrue();
    }
}
