package com.yhs.livestreaming.recording.in;

import com.yhs.livestreaming.recording.app.RecordingDeletionService;
import com.yhs.livestreaming.recording.app.RecordingInspectionService;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Component;

/**
 * 녹화 검사 실행(RC-D031 (4)). 기동 직후부터 이 모듈 전용 단일 스레드에서 10초 fixed delay로 돈다. 그래서 회차끼리 겹치지 않고, MediaMTX가 느려도
 * 공용 스케줄러를 막지 않는다. 방송 이벤트가 앞당기는 검사도 같은 스레드에서 돌고, 기다리는 것은 하나로 합친다. 실행기는 Bean으로
 * 등록하지 않아 global {@code taskScheduler} 선택을 바꾸지 않는다. {@code recording.inspection.enabled=false}면 이 빈이 없다.
 */
@Component
@ConditionalOnProperty(prefix = "recording.inspection", name = "enabled", havingValue = "true", matchIfMissing = true)
public class RecordingInspectionRunner {

    private static final Logger log = LoggerFactory.getLogger(RecordingInspectionRunner.class);
    private static final String THREAD_PREFIX = "recording-inspect-";
    private static final int STOP_WAIT_SECONDS = 5;

    private final Runnable tick;
    private final Runnable inspect;
    private final Duration interval;
    private final AtomicBoolean wakePending = new AtomicBoolean();
    private ThreadPoolTaskScheduler executor;

    @Autowired
    RecordingInspectionRunner(RecordingInspectionService service, RecordingDeletionService deletions) {
        this(() -> {
            deletions.processRequested(); // 지운 녹화의 수집을 이어지는 검사가 바로 끝낼 수 있게 먼저 한다
            service.tick();
        }, () -> {
            deletions.processRequested();
            service.inspect();
        }, Duration.ofSeconds(10));
    }

    RecordingInspectionRunner(Runnable tick, Runnable inspect, Duration interval) {
        this.tick = tick;
        this.inspect = inspect;
        this.interval = interval;
    }

    @EventListener(ApplicationReadyEvent.class)
    public synchronized void start() {
        if (executor != null) {
            return;
        }
        executor = new ThreadPoolTaskScheduler();
        executor.setPoolSize(1);
        executor.setThreadNamePrefix(THREAD_PREFIX);
        executor.setAwaitTerminationSeconds(STOP_WAIT_SECONDS);
        executor.initialize();
        executor.scheduleWithFixedDelay(() -> run(tick), Instant.now(), interval);
    }

    /** 다음 주기를 기다리지 않고 한 번 검사한다. 이미 기다리는 것이 있으면 더하지 않는다. 기동 전·종료 뒤에는 아무것도 하지 않는다. */
    public synchronized void wake() {
        if (executor == null || !wakePending.compareAndSet(false, true)) {
            return;
        }
        try {
            executor.execute(() -> {
                wakePending.set(false); // 검사 전에 풀어야 검사 도중 온 이벤트를 놓치지 않는다
                run(inspect);
            });
        } catch (TaskRejectedException ex) {
            wakePending.set(false); // 종료 중이다
        }
    }

    private static void run(Runnable work) {
        try {
            work.run();
        } catch (RuntimeException ex) {
            // 방송별 실패는 서비스가 격리한다. 여기에 오는 것은 목록 조회 실패처럼 회차 전체의 오류다. 다음 회차에 다시 돈다
            log.error("녹화 검사 실행 실패: type={}", ex.getClass().getName());
        }
    }

    @PreDestroy
    public void stop() {
        ThreadPoolTaskScheduler running;
        synchronized (this) {
            running = executor;
        }
        if (running != null) {
            running.shutdown();
        }
    }
}
