package com.yhs.livestreaming.broadcast.in;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import com.yhs.livestreaming.broadcast.app.BroadcastAutoEndService;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

/** BC-T023·T069: 자동 종료 작업은 공용 스케줄러에 5초 fixed delay로 등록하고, 설정으로 끄며, 예외 뒤에도 다음 실행이 이어진다(BC-D064). */
@ExtendWith(OutputCaptureExtension.class)
class BroadcastAutoEndSchedulerTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(ServiceConfig.class, BroadcastAutoEndScheduler.class);

    @Test
    void schedulerExistsByDefaultAndIsOffWhenDisabled() {
        runner.run(context -> assertThat(context).hasSingleBean(BroadcastAutoEndScheduler.class));
        runner.withPropertyValues("broadcast.auto-end.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(BroadcastAutoEndScheduler.class));
    }

    @Test
    void registersFiveSecondFixedDelayTaskOnTheSharedRegistrar() {
        ScheduledTaskRegistrar registrar = new ScheduledTaskRegistrar();

        new BroadcastAutoEndScheduler(null).configureTasks(registrar);

        assertThat(registrar.getFixedDelayTaskList()).singleElement().satisfies(task -> {
            assertThat(task.getIntervalDuration()).isEqualTo(Duration.ofSeconds(5));
            assertThat(task.getInitialDelayDuration()).isEqualTo(Duration.ofSeconds(5));
        });
        assertThat(registrar.getScheduler()).isNull(); // 공용 스케줄러 선택을 바꾸지 않는다
        assertThat(registrar.getFixedRateTaskList()).isEmpty();
        assertThat(registrar.getCronTaskList()).isEmpty();
    }

    @Test
    void failureIsLoggedAndSwallowedSoTheNextRunHappens(CapturedOutput output) {
        AtomicInteger calls = new AtomicInteger();
        BroadcastAutoEndScheduler scheduler = new BroadcastAutoEndScheduler(new BroadcastAutoEndService(null, null,
                null) {
            @Override
            public void runOnce() {
                calls.incrementAndGet();
                throw new IllegalStateException("db down");
            }
        });

        assertThatCode(scheduler::run).doesNotThrowAnyException();
        assertThatCode(scheduler::run).doesNotThrowAnyException();

        assertThat(calls).hasValue(2);
        assertThat(output.getAll()).contains("WARN").contains("IllegalStateException");
    }

    @Configuration(proxyBeanMethods = false)
    static class ServiceConfig {
        @Bean
        BroadcastAutoEndService broadcastAutoEndService() {
            return new BroadcastAutoEndService(null, null, null) {
                @Override
                public void runOnce() {
                }
            };
        }
    }
}
