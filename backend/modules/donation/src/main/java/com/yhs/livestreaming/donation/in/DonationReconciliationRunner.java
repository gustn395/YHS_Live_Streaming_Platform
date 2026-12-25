package com.yhs.livestreaming.donation.in;

import com.yhs.livestreaming.donation.app.DonationReconciliationProperties;
import com.yhs.livestreaming.donation.app.DonationReconciliationService;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Component;

/**
 * 결제 대사 실행(DN-D031 (1)). 기동이 끝난 뒤 이 모듈 전용 단일 스레드에서 fixed delay로 돈다. PG 조회가 느려도 공용 스케줄러(방송 자동 종료 등)를
 * 막지 않고, 주기끼리 겹치지 않는다. 실행기는 Bean으로 등록하지 않아 공용 스케줄러(global {@code taskScheduler}) 선택을 바꾸지 않는다. 컨텍스트가
 * 닫히면 도는 중인 주기를 중단시키고 최대 5초 기다린다. {@code donation.reconciliation.enabled=false}면 이 빈이 없다.
 */
@Component
@ConditionalOnProperty(prefix = "donation.reconciliation", name = "enabled", havingValue = "true",
        matchIfMissing = true)
public class DonationReconciliationRunner {

    private static final Logger log = LoggerFactory.getLogger(DonationReconciliationRunner.class);
    private static final String THREAD_PREFIX = "donation-reconcile-";
    private static final int STOP_WAIT_SECONDS = 5;

    private final DonationReconciliationService service;
    private final Duration interval;
    private ThreadPoolTaskScheduler executor;

    DonationReconciliationRunner(DonationReconciliationService service, DonationReconciliationProperties properties) {
        this.service = service;
        this.interval = properties.interval();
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
            log.error("후원 결제 대사 실행 실패: type={}", ex.getClass().getName());
        }
    }

    @PreDestroy
    public synchronized void stop() {
        if (executor != null) {
            executor.shutdown();
        }
    }
}
