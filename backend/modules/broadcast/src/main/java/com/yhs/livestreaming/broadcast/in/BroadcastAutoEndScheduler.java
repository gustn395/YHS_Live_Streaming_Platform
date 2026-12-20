package com.yhs.livestreaming.broadcast.in;

import com.yhs.livestreaming.broadcast.app.BroadcastAutoEndService;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.FixedDelayTask;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;
import org.springframework.stereotype.Component;

/**
 * 재연결 마감이 지난 방송의 자동 종료 실행(BC-D062·BC-D064 (4)). 공용 스케줄러(global이 직접 등록한 {@code taskScheduler},
 * G-D016)에 5초 fixed delay로 등록하고 스케줄러 선택은 바꾸지 않는다. 첫 실행도 5초 뒤다.
 * {@code broadcast.auto-end.enabled=false}면 이 빈이 없어 자동으로 돌지 않는다. 실패는 WARN으로 남기고 삼켜 다음 실행이
 * 이어진다(BC-D064 (5)).
 */
@Component
@ConditionalOnProperty(prefix = "broadcast.auto-end", name = "enabled", havingValue = "true", matchIfMissing = true)
public class BroadcastAutoEndScheduler implements SchedulingConfigurer {

    static final Duration INTERVAL = Duration.ofSeconds(5);

    private static final Logger log = LoggerFactory.getLogger(BroadcastAutoEndScheduler.class);

    private final BroadcastAutoEndService service;

    BroadcastAutoEndScheduler(BroadcastAutoEndService service) {
        this.service = service;
    }

    @Override
    public void configureTasks(ScheduledTaskRegistrar registrar) {
        registrar.addFixedDelayTask(new FixedDelayTask(this::run, INTERVAL, INTERVAL));
    }

    void run() {
        try {
            service.runOnce();
        } catch (RuntimeException ex) {
            log.warn("방송 자동 종료 실행 실패: error={}", ex.getClass().getSimpleName());
        }
    }
}
