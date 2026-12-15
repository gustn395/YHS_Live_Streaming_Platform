package com.yhs.livestreaming.chat.in;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.yhs.livestreaming.chat.app.ChatPresenceProperties;
import com.yhs.livestreaming.chat.app.ChatPresenceService;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.scheduling.config.FixedDelayTask;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

/** CH-T027(갱신 신호 몫): 운영 기본값은 켜짐이고, 공용 스케줄러 작업은 신호만 준다(CH-D045 (2)·CH-D046 (1)). */
class ChatPresenceRefreshSchedulerTest {

    private final ChatPresenceService presence = mock(ChatPresenceService.class);
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withBean(ChatPresenceService.class, () -> presence)
            .withBean(ChatPresenceProperties.class, () -> new ChatPresenceProperties(null, null))
            .withUserConfiguration(ChatPresenceRefreshScheduler.class);

    @Test
    void isOnByDefaultAndOffOnlyWhenDisabled() {
        runner.run(context -> assertThat(context).hasSingleBean(ChatPresenceRefreshScheduler.class));
        runner.withPropertyValues("chat.presence.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(ChatPresenceRefreshScheduler.class));
    }

    @Test
    void registersOneTaskThatOnlySignals() {
        ScheduledTaskRegistrar registrar = new ScheduledTaskRegistrar();
        new ChatPresenceRefreshScheduler(presence, new ChatPresenceProperties(null, null)).configureTasks(registrar);

        assertThat(registrar.getFixedDelayTaskList()).singleElement().satisfies(task -> {
            assertThat(((FixedDelayTask) task).getIntervalDuration()).isEqualTo(Duration.ofSeconds(20));
            verifyNoInteractions(presence);
            task.getRunnable().run();
            verify(presence).requestRefresh();
        });
    }
}
