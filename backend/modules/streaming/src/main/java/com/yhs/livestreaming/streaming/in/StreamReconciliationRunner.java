package com.yhs.livestreaming.streaming.in;

import com.yhs.livestreaming.streaming.app.StreamReconciliationService;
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
 * Streaming 대사 실행(ST-D039 (1)). 기동이 끝난 뒤 이 모듈 전용 단일 스레드에서 10초 fixed delay로 돈다. 외부 조회가 느려도 공용
 * 스케줄러(방송 자동 종료 등)를 막지 않고, 주기끼리 겹치지 않는다. 실행기는 Bean으로 등록하지 않아 공용 스케줄러(global {@code taskScheduler})
 * 선택을 바꾸지 않는다. 이 빈이 사라질 때(컨텍스트 종료) 도는 중인 주기를 중단시키고 그 주기가 끝나기를 최대 5초 기다린다(실행기 종료까지이며, 작업
 * 스레드 객체가 사라지는 시점까지는 기다리지 않는다). 그래야 뒤이어 닫히는 DB 연결을 쓰지 않는다. {@code streaming.reconciliation.enabled=false}면 이 빈이 없다.
 */
@Component
@ConditionalOnProperty(prefix = "streaming.reconciliation", name = "enabled", havingValue = "true",
        matchIfMissing = true)
public class StreamReconciliationRunner {

    private static final Logger log = LoggerFactory.getLogger(StreamReconciliationRunner.class);
    private static final String THREAD_PREFIX = "stream-reconcile-";
    private static final int STOP_WAIT_SECONDS = 5;

    private final StreamReconciliationService service;
    private final Duration interval;
    private ThreadPoolTaskScheduler executor;

    @Autowired
    StreamReconciliationRunner(StreamReconciliationService service) {
        this(service, Duration.ofSeconds(10));
    }

    StreamReconciliationRunner(StreamReconciliationService service, Duration interval) {
        this.service = service;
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
        executor.scheduleWithFixedDelay(this::cycle, Instant.now(), interval);
    }

    private void cycle() {
        try {
            service.reconcile();
        } catch (RuntimeException ex) {
            // 작업별 실패는 서비스가 격리하고 기록한다. 여기에 오는 것은 예상하지 못한 오류다
            log.error("Streaming 대사 실행 실패: type={}", ex.getClass().getName());
        }
    }

    @PreDestroy
    public synchronized void stop() {
        if (executor != null) {
            executor.shutdown();
        }
    }
}
