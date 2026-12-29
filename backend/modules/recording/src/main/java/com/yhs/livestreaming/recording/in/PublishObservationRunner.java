package com.yhs.livestreaming.recording.in;

import com.yhs.livestreaming.recording.app.PublishObservationService;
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
 * 송출 관찰 실행(RC-D040). 녹화 검사({@link RecordingInspectionRunner})와 다른 전용 스레드에서 10초 fixed delay로 돌아 한도 검사와 중지
 * 요청을 늦추지 않는다(RC-D046 (8)). 회차끼리 겹치지 않으므로 DB 커넥션과 Control API 연결을 많아야 하나씩 쓴다.
 */
@Component
@ConditionalOnProperty(prefix = "recording.inspection", name = "enabled", havingValue = "true", matchIfMissing = true)
public class PublishObservationRunner {

    private static final Logger log = LoggerFactory.getLogger(PublishObservationRunner.class);
    private static final int STOP_WAIT_SECONDS = 5;

    private final Runnable observe;
    private final Duration interval;
    private ThreadPoolTaskScheduler executor;

    @Autowired
    PublishObservationRunner(PublishObservationService service) {
        this(service::observe, Duration.ofSeconds(10));
    }

    PublishObservationRunner(Runnable observe, Duration interval) {
        this.observe = observe;
        this.interval = interval;
    }

    @EventListener(ApplicationReadyEvent.class)
    public synchronized void start() {
        if (executor != null) {
            return;
        }
        executor = new ThreadPoolTaskScheduler();
        executor.setPoolSize(1);
        executor.setThreadNamePrefix("recording-observe-");
        executor.setAwaitTerminationSeconds(STOP_WAIT_SECONDS);
        executor.initialize();
        executor.scheduleWithFixedDelay(this::run, Instant.now(), interval);
    }

    private void run() {
        try {
            observe.run();
        } catch (RuntimeException ex) {
            log.error("송출 관찰 실행 실패: type={}", ex.getClass().getName());
        }
    }

    @PreDestroy
    public synchronized void stop() {
        if (executor != null) {
            executor.shutdown();
        }
    }
}
