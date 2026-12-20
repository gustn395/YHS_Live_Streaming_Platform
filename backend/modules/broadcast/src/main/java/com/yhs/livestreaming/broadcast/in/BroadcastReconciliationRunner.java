package com.yhs.livestreaming.broadcast.in;

import com.yhs.livestreaming.broadcast.app.BroadcastReconciliationService;
import com.yhs.livestreaming.broadcast.app.ReconciliationRun;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.ScheduledFuture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Component;

/**
 * 기동 뒤 1회 LIVE 대사 실행(BC-D064). 기동 완료 이벤트에서는 대사 실행을 만들고 작업만 등록한다(포트를 부르지 않는다). 작업은 이
 * 모듈 전용 단일 스레드 실행기에서 5초 fixed delay로 돌아 외부 포트 지연이 공용 스케줄러(자동 종료·다른 모듈 작업)를 막지 않고,
 * 대사끼리 겹치지 않는다. 실행기는 Bean으로 등록하지 않아 공용 스케줄러(global {@code taskScheduler}) 선택을 바꾸지 않는다. 앱 종료
 * 때는 진행 중인 한 번을 중단(인터럽트)시키고 그 한 번이 끝나기를 최대 5초 기다린다(RF-02 F08, streaming·chat 실행기와 같다). 대상이
 * 모두 끝나면 작업을 멈춘다. {@code broadcast.reconciliation.enabled=false}면 이 빈이 없다.
 */
@Component
@ConditionalOnProperty(prefix = "broadcast.reconciliation", name = "enabled", havingValue = "true",
        matchIfMissing = true)
public class BroadcastReconciliationRunner {

    static final String THREAD_PREFIX = "broadcast-reconcile-";
    /** 앱 종료 때 진행 중인 대사 한 번이 끝나기를 기다리는 최대 시간(RF-02 F08, streaming·chat 실행기와 같다). */
    private static final int STOP_WAIT_SECONDS = 5;

    private static final Logger log = LoggerFactory.getLogger(BroadcastReconciliationRunner.class);

    private final BroadcastReconciliationService service;
    private final Duration interval;
    private ThreadPoolTaskScheduler executor;
    private volatile ScheduledFuture<?> future;

    @Autowired
    BroadcastReconciliationRunner(BroadcastReconciliationService service) {
        this(service, Duration.ofSeconds(5));
    }

    BroadcastReconciliationRunner(BroadcastReconciliationService service, Duration interval) {
        this.service = service;
        this.interval = interval;
    }

    @EventListener(ApplicationReadyEvent.class)
    public synchronized void start() {
        if (executor != null) {
            return;
        }
        Optional<ReconciliationRun> run = service.start();
        if (run.isEmpty()) {
            return; // 구현체 없음: 서비스가 WARN을 남겼다
        }
        executor = new ThreadPoolTaskScheduler();
        executor.setPoolSize(1);
        executor.setThreadNamePrefix(THREAD_PREFIX);
        executor.setAwaitTerminationSeconds(STOP_WAIT_SECONDS);
        executor.initialize();
        ReconciliationRun reconciliation = run.get();
        future = executor.scheduleWithFixedDelay(() -> step(reconciliation), Instant.now(), interval);
    }

    private void step(ReconciliationRun run) {
        try {
            if (run.isFinished()) {
                ScheduledFuture<?> scheduled = future;
                if (scheduled != null) {
                    scheduled.cancel(false);
                }
                return;
            }
            run.step();
        } catch (RuntimeException ex) {
            log.warn("LIVE 대사 실행 실패: error={}", ex.getClass().getSimpleName());
        }
    }

    @PreDestroy
    public synchronized void stop() {
        if (executor != null) {
            executor.shutdown();
        }
    }
}
