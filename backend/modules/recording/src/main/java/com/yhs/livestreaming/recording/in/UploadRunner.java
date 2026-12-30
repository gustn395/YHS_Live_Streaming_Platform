package com.yhs.livestreaming.recording.in;

import com.yhs.livestreaming.recording.app.UploadService;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Component;

/**
 * 업로드 실행(RC-D052 (1)). 후처리와 다른 전용 스레드 하나라 병합을 막지 않고, 미완료 업로드 정리가 진행 중인 업로드와 겹치지 않는다. 처리할
 * 것이 없으면 10초마다 확인만 한다. 삭제·만료된 녹화의 물리 정리도 여기서 한다. Storage 설정이 없으면 로컬 파일만 지운다.
 */
@Component
public class UploadRunner {

    private static final Logger log = LoggerFactory.getLogger(UploadRunner.class);
    /** 보내던 조각을 끊고 업로드를 취소하는 데는 충분하다. Storage가 답하지 않으면 다 기다리지 않는다. */
    private static final int STOP_WAIT_SECONDS = 15;

    private final Runnable tick;
    private final Runnable cancel;
    private final Duration interval;
    private final int stopWaitSeconds;
    private ThreadPoolTaskScheduler executor;

    @Autowired
    UploadRunner(UploadService service) {
        this(service::tick, service::stop, Duration.ofSeconds(10), STOP_WAIT_SECONDS);
    }

    UploadRunner(Runnable tick, Runnable cancel, Duration interval, int stopWaitSeconds) {
        this.tick = tick;
        this.cancel = cancel;
        this.interval = interval;
        this.stopWaitSeconds = stopWaitSeconds;
    }

    @EventListener(ApplicationReadyEvent.class)
    public synchronized void start() {
        if (executor != null) {
            return;
        }
        executor = new ThreadPoolTaskScheduler();
        executor.setPoolSize(1);
        executor.setThreadNamePrefix("recording-upload-");
        // 응답 없는 요청이 제한 시간까지 Backend의 종료를 붙잡지 않게 한다. 중간에 끊겨도 다음 기동이 이어서 한다
        executor.setDaemon(true);
        // 스레드를 중단하면 공개를 저장하는 DB 작업까지 실패한다. 취소를 알리고 스스로 끝나기를 기다린다
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(stopWaitSeconds);
        executor.initialize();
        executor.scheduleWithFixedDelay(this::run, Instant.now(), interval);
    }

    private void run() {
        try {
            tick.run();
        } catch (RuntimeException ex) {
            log.error("다시보기 업로드 실행 실패: type={}", ex.getClass().getName());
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
