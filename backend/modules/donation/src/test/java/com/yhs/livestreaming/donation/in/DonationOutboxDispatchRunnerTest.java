package com.yhs.livestreaming.donation.in;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.yhs.livestreaming.donation.app.DonationOutboxDispatchService;
import com.yhs.livestreaming.donation.app.DonationOutboxProperties;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** DN-T057·T059: 전달은 전용 스레드 하나에서 반복되고 설정으로 끄며, 소비자가 없으면 WARN 한 번만 남기고 돌지 않는다. */
@ExtendWith(OutputCaptureExtension.class)
class DonationOutboxDispatchRunnerTest {

    private static final DonationOutboxProperties FAST =
            new DonationOutboxProperties(Duration.ofMillis(10), null, null, null, null);
    private static final String HELD = "후원 확정 이벤트의 소비자가 없어";

    private final List<DonationOutboxDispatchRunner> started = new CopyOnWriteArrayList<>();

    @AfterEach
    void stopAll() {
        started.forEach(DonationOutboxDispatchRunner::stop);
    }

    private static DonationOutboxDispatchService service(boolean hasConsumer, Runnable cycle) {
        DonationOutboxDispatchService service = mock(DonationOutboxDispatchService.class);
        given(service.hasConsumer()).willReturn(hasConsumer);
        doAnswer(call -> {
            cycle.run();
            return null;
        }).when(service).dispatch();
        return service;
    }

    private DonationOutboxDispatchRunner start(DonationOutboxDispatchService service) {
        DonationOutboxDispatchRunner runner = new DonationOutboxDispatchRunner(service, FAST);
        started.add(runner);
        runner.start();
        return runner;
    }

    @Test
    void cyclesRepeatOnOneDedicatedThreadEvenAfterAnException() throws Exception {
        CountDownLatch cycles = new CountDownLatch(3);
        List<String> threads = new CopyOnWriteArrayList<>();

        start(service(true, () -> {
            threads.add(Thread.currentThread().getName());
            cycles.countDown();
            throw new IllegalStateException("비밀 메시지");
        }));

        assertThat(cycles.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(threads).allMatch(name -> name.startsWith("donation-outbox-")).containsOnly(threads.get(0));
    }

    @Test
    void stopEndsTheCycles() throws Exception {
        CountDownLatch first = new CountDownLatch(1);
        List<Integer> cycles = new CopyOnWriteArrayList<>();
        DonationOutboxDispatchRunner runner = start(service(true, () -> {
            cycles.add(1);
            first.countDown();
        }));
        assertThat(first.await(5, TimeUnit.SECONDS)).isTrue();

        runner.stop();
        int stoppedAt = cycles.size();
        Thread.sleep(100);

        assertThat(cycles).hasSize(stoppedAt);
    }

    @Test
    void withoutAConsumerItWarnsOnceAndNeverDispatches(CapturedOutput output) throws Exception {
        DonationOutboxDispatchService service = service(false, () -> { });

        DonationOutboxDispatchRunner runner = start(service);
        runner.start();
        Thread.sleep(100);

        verify(service, never()).dispatch();
        assertThat(output.getAll().split(HELD, -1)).hasSize(2);
    }

    @Test
    void startsAfterTheApplicationIsReadyUnlessDisabled() {
        CountDownLatch cycle = new CountDownLatch(1);
        ApplicationContextRunner context = new ApplicationContextRunner()
                .withBean(DonationOutboxDispatchService.class, () -> service(true, cycle::countDown))
                .withPropertyValues("donation.outbox.interval=10ms")
                .withUserConfiguration(DonationOutboxDispatchRunner.class);

        context.withPropertyValues("donation.outbox.enabled=false")
                .run(c -> assertThat(c).doesNotHaveBean(DonationOutboxDispatchRunner.class));
        context.run(c -> {
            assertThat(c).hasSingleBean(DonationOutboxDispatchRunner.class);
            c.publishEvent(new ApplicationReadyEvent(new SpringApplication(), new String[0], c, Duration.ZERO));
            assertThat(cycle.await(5, TimeUnit.SECONDS)).isTrue();
        });
    }
}
