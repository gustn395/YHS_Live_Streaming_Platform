package com.yhs.livestreaming.chat.in;

import com.yhs.livestreaming.chat.app.ChatPresenceProperties;
import com.yhs.livestreaming.chat.app.ChatPresenceService;
import java.time.Duration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.FixedDelayTask;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;
import org.springframework.stereotype.Component;

/**
 * 접속 기록 갱신 신호(CH-D045 (2)·CH-D046 (1)). 공용 스케줄러에서는 신호만 주고 바로 돌아오며, Redis·DB 작업은 전용 스레드가 한다.
 * {@code chat.presence.enabled=false}면 이 빈이 없어 자동으로 갱신하지 않는다(테스트용. 끄면 기록이 만료 시간 뒤 사라진다).
 */
@Component
@ConditionalOnProperty(prefix = "chat.presence", name = "enabled", havingValue = "true", matchIfMissing = true)
class ChatPresenceRefreshScheduler implements SchedulingConfigurer {

    private final ChatPresenceService presence;
    private final Duration interval;

    ChatPresenceRefreshScheduler(ChatPresenceService presence, ChatPresenceProperties properties) {
        this.presence = presence;
        this.interval = properties.refreshInterval();
    }

    @Override
    public void configureTasks(ScheduledTaskRegistrar registrar) {
        registrar.addFixedDelayTask(new FixedDelayTask(presence::requestRefresh, interval, interval));
    }
}
