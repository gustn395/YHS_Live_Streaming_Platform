package com.yhs.livestreaming.recording.in;

import com.yhs.livestreaming.recording.app.RecordingProperties;
import com.yhs.livestreaming.recording.app.RecordingReconcileService;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Component;

/**
 * 대사 실행(RC-D058 (1)). 기동 직후부터 전용 스레드 하나에서 10분 fixed delay로 돌아 회차가 겹치지 않는다. 녹화 폴더를 설정하지 않았으면 모든
 * 방송이 확인 실패로 기록되므로 시작하지 않는다. {@code recording.reconcile.enabled=false}면 이 빈이 없다.
 */
@Component
@ConditionalOnProperty(prefix = "recording.reconcile", name = "enabled", havingValue = "true", matchIfMissing = true)
public class RecordingReconcileRunner {

    private static final Logger log = LoggerFactory.getLogger(RecordingReconcileRunner.class);
    private static final int STOP_WAIT_SECONDS = 5;

    private final Runnable tick;
    private final Runnable cancel;
    private final Duration interval;
    private final boolean enabled;
    private ThreadPoolTaskScheduler executor;

    @Autowired
    RecordingReconcileRunner(RecordingReconcileService service, RecordingProperties properties) {
        this(service::tick, service::stop, Duration.ofMinutes(10), properties.root() != null);
    }

    RecordingReconcileRunner(Runnable tick, Runnable cancel, Duration interval, boolean enabled) {
        this.tick = tick;
        this.cancel = cancel;
        this.interval = interval;
        this.enabled = enabled;
    }

    @EventListener(ApplicationReadyEvent.class)
    public synchronized void start() {
        if (!enabled || executor != null) {
            return;
        }
        executor = new ThreadPoolTaskScheduler();
        executor.setPoolSize(1);
        executor.setThreadNamePrefix("recording-reconcile-");
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(STOP_WAIT_SECONDS);
        executor.initialize();
        executor.scheduleWithFixedDelay(this::run, Instant.now(), interval);
    }

    private void run() {
        try {
            tick.run();
        } catch (RuntimeException ex) {
            log.error("녹화 대사 실행 실패: type={}", ex.getClass().getName());
        }
    }

    @PreDestroy
    public synchronized void stop() {
        cancel.run();
        if (executor != null) {
            executor.shutdown();
        }
    }
}
