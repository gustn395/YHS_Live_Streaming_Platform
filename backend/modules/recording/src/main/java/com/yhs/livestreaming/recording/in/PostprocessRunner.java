package com.yhs.livestreaming.recording.in;

import com.yhs.livestreaming.recording.app.PostprocessService;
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
 * 후처리 실행(RC-D045 (1)). 전용 스레드 하나라 동시에 하나만 처리한다. 처리할 것이 없으면 10초마다 확인만 한다.
 * {@code recording.postprocess.enabled=false}면 이 빈이 없다.
 */
@Component
@ConditionalOnProperty(prefix = "recording.postprocess", name = "enabled", havingValue = "true", matchIfMissing = true)
public class PostprocessRunner {

    private static final Logger log = LoggerFactory.getLogger(PostprocessRunner.class);
    /** 취소를 알아채는 0.1초, 프로그램 종료를 기다리는 5초, 상태를 되돌리는 시간을 더한 것보다 길다. */
    private static final int STOP_WAIT_SECONDS = 15;

    private final Runnable tick;
    private final Runnable cancel;
    private final Duration interval;
    private ThreadPoolTaskScheduler executor;

    @Autowired
    PostprocessRunner(PostprocessService service) {
        this(service::tick, service::stop, Duration.ofSeconds(10));
    }

    PostprocessRunner(Runnable tick, Runnable cancel, Duration interval) {
        this.tick = tick;
        this.cancel = cancel;
        this.interval = interval;
    }

    @EventListener(ApplicationReadyEvent.class)
    public synchronized void start() {
        if (executor != null) {
            return;
        }
        executor = new ThreadPoolTaskScheduler();
        executor.setPoolSize(1);
        executor.setThreadNamePrefix("recording-postprocess-");
        // 스레드를 중단하면 상태를 되돌리는 DB 작업까지 실패한다. 취소를 알리고 스스로 끝나기를 기다린다
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(STOP_WAIT_SECONDS);
        executor.initialize();
        executor.scheduleWithFixedDelay(this::run, Instant.now(), interval);
    }

    private void run() {
        try {
            tick.run();
        } catch (RuntimeException ex) {
            log.error("녹화 후처리 실행 실패: type={}", ex.getClass().getName());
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
