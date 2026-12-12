package com.yhs.livestreaming.streaming.in;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.streaming.app.ReconciliationServiceStub;
import com.yhs.livestreaming.streaming.app.StreamReconciliationService;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * ST-T047: 대사는 전용 단일 스레드에서 돌고(공용 스케줄러를 막지 않는다), 예외 뒤에도 이어지며, Spring 컨텍스트가 닫히면 끝난다
 * (ST-D039 (1)). 설정으로 끈다.
 */
class StreamReconciliationRunnerTest {

    private static final Duration FAST = Duration.ofMillis(10);

    private final List<StreamReconciliationRunner> started = new CopyOnWriteArrayList<>();

    @AfterEach
    void stopAll() {
        started.forEach(StreamReconciliationRunner::stop);
    }

    private StreamReconciliationRunner start(Runnable cycle) {
        StreamReconciliationRunner runner = new StreamReconciliationRunner(new ReconciliationServiceStub(cycle), FAST);
        started.add(runner);
        runner.start();
        return runner;
    }

    @Test
    void runnerExistsByDefaultAndIsOffWhenDisabled() {
        ApplicationContextRunner context = new ApplicationContextRunner()
                .withUserConfiguration(ServiceConfig.class, StreamReconciliationRunner.class);
        context.run(c -> assertThat(c).hasSingleBean(StreamReconciliationRunner.class));
        context.withPropertyValues("streaming.reconciliation.enabled=false")
                .run(c -> assertThat(c).doesNotHaveBean(StreamReconciliationRunner.class));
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
        assertThat(threads).allMatch(name -> name.startsWith("stream-reconcile-")).containsOnly(threads.get(0));
    }

    @Test
    void cyclesDoNotOverlap() throws Exception {
        AtomicInteger running = new AtomicInteger();
        AtomicInteger maxRunning = new AtomicInteger();
        CountDownLatch cycles = new CountDownLatch(3);

        StreamReconciliationRunner runner = start(() -> {
            maxRunning.accumulateAndGet(running.incrementAndGet(), Math::max);
            sleep(50);
            running.decrementAndGet();
            cycles.countDown();
        });
        runner.start(); // 이벤트가 다시 와도 하나만 돈다

        assertThat(cycles.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(maxRunning).hasValue(1);
    }

    /** 컨텍스트가 준비되면 시작하고, 닫히면 도는 중이던 주기를 중단시키고 스레드가 끝난 뒤 돌아온다. */
    @Test
    void contextStartsTheThreadAndEndsItOnClose() {
        CountDownLatch entered = new CountDownLatch(1);
        AtomicReference<Thread> thread = new AtomicReference<>();
        BlockingConfig.cycle = () -> {
            thread.set(Thread.currentThread());
            entered.countDown();
            sleep(60_000);
        };

        new ApplicationContextRunner().withUserConfiguration(BlockingConfig.class, StreamReconciliationRunner.class)
                .run(context -> {
                    assertThat(thread.get()).isNull();
                    context.publishEvent(new ApplicationReadyEvent(new SpringApplication(), new String[0],
                            context.getSourceApplicationContext(), Duration.ZERO));
                    assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
                });

        assertThat(thread.get().isAlive()).isFalse();
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class ServiceConfig {
        @Bean
        StreamReconciliationService service() {
            return new ReconciliationServiceStub(() -> { });
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class BlockingConfig {
        static volatile Runnable cycle;

        @Bean
        StreamReconciliationService service() {
            return new ReconciliationServiceStub(() -> cycle.run());
        }
    }
}
