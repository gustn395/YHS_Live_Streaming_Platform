package com.yhs.livestreaming.global.scheduling;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.task.TaskSchedulingAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 * GL-T020: 스케줄링 활성화는 global 공통 설정이다(G-D016). 각 작업의 자동 실행 여부는 모듈 설정이 정한다.
 * GL-T024: 다른 {@link TaskScheduler} 빈(예: STOMP 브로커의 {@code messageBrokerTaskScheduler})이 있어도 공용
 * {@code taskScheduler}가 Boot 설정({@code spring.task.scheduling.*})대로 있고, 정기 작업은 공용 스케줄러에서 돈다.
 */
class GlobalSchedulingConfigTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(TaskSchedulingAutoConfiguration.class))
            .withUserConfiguration(GlobalSchedulingConfig.class);

    @Test
    void enablesScheduledAnnotationProcessing() {
        runner.run(context -> assertThat(context).hasSingleBean(ScheduledAnnotationBeanPostProcessor.class));
    }

    @Test
    void providesSingleCommonSchedulerWithBootDefaultsWhenNoOtherSchedulerExists() {
        runner.run(context -> {
            assertThat(context.getBeansOfType(TaskScheduler.class)).containsOnlyKeys("taskScheduler");
            ThreadPoolTaskScheduler common = context.getBean("taskScheduler", ThreadPoolTaskScheduler.class);
            assertThat(common.getThreadNamePrefix()).isEqualTo("scheduling-");
            assertThat(common.getScheduledThreadPoolExecutor().getCorePoolSize()).isOne();
        });
    }

    @Test
    void keepsCommonSchedulerSeparateFromAnotherSchedulerBean() {
        runner.withUserConfiguration(BrokerSchedulerConfiguration.class).run(context -> {
            assertThat(context.getBeansOfType(TaskScheduler.class))
                    .containsOnlyKeys("taskScheduler", "messageBrokerTaskScheduler");
            ThreadPoolTaskScheduler common = context.getBean("taskScheduler", ThreadPoolTaskScheduler.class);
            assertThat(common).isNotSameAs(context.getBean("messageBrokerTaskScheduler"));
            assertThat(common.getThreadNamePrefix()).isEqualTo("scheduling-");
        });
    }

    @Test
    void appliesSpringTaskSchedulingPropertiesWhenAnotherSchedulerBeanExists() {
        runner.withUserConfiguration(BrokerSchedulerConfiguration.class)
                .withPropertyValues("spring.task.scheduling.pool.size=3",
                        "spring.task.scheduling.thread-name-prefix=gl-sched-")
                .run(context -> {
                    ThreadPoolTaskScheduler common = context.getBean("taskScheduler", ThreadPoolTaskScheduler.class);
                    assertThat(common.getThreadNamePrefix()).isEqualTo("gl-sched-");
                    assertThat(common.getScheduledThreadPoolExecutor().getCorePoolSize()).isEqualTo(3);
                });
    }

    @Test
    void runsScheduledTasksOnCommonSchedulerWhenAnotherSchedulerBeanExists() {
        runner.withUserConfiguration(BrokerSchedulerConfiguration.class, ThreadRecordingJob.class).run(context -> {
            ThreadRecordingJob job = context.getBean(ThreadRecordingJob.class);
            assertThat(job.ran.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(job.thread).startsWith("scheduling-");
        });
    }

    @Configuration(proxyBeanMethods = false)
    static class BrokerSchedulerConfiguration {

        @Bean
        ThreadPoolTaskScheduler messageBrokerTaskScheduler() {
            ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
            scheduler.setThreadNamePrefix("MessageBroker-");
            return scheduler;
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class ThreadRecordingJob {
        final CountDownLatch ran = new CountDownLatch(1);
        volatile String thread;

        @Scheduled(fixedDelay = 50)
        void record() {
            thread = Thread.currentThread().getName();
            ran.countDown();
        }
    }
}
