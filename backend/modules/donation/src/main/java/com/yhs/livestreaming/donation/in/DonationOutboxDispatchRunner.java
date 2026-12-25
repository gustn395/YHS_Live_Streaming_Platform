package com.yhs.livestreaming.donation.in;

import com.yhs.livestreaming.donation.app.DonationOutboxDispatchService;
import com.yhs.livestreaming.donation.app.DonationOutboxProperties;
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
 * Outbox 전달 실행(DN-D045 (1)). 기동이 끝난 뒤 전용 단일 스레드에서 fixed delay로 돈다. 소비자가 느려도 공용 스케줄러와 결제 대사를 막지 않는다.
 * 소비 포트 구현체가 없으면 WARN을 한 번 남기고 돌지 않는다(DN-D042). 컨텍스트가 닫히면 도는 중인 주기를 중단시키고 최대 5초 기다린다.
 * {@code donation.outbox.enabled=false}면 이 빈이 없다.
 */
@Component
@ConditionalOnProperty(prefix = "donation.outbox", name = "enabled", havingValue = "true", matchIfMissing = true)
public class DonationOutboxDispatchRunner {

    private static final Logger log = LoggerFactory.getLogger(DonationOutboxDispatchRunner.class);
    private static final String THREAD_PREFIX = "donation-outbox-";
    private static final int STOP_WAIT_SECONDS = 5;

    private final DonationOutboxDispatchService service;
    private final Duration interval;
    private boolean started;
    private ThreadPoolTaskScheduler executor;

    DonationOutboxDispatchRunner(DonationOutboxDispatchService service, DonationOutboxProperties properties) {
        this.service = service;
        this.interval = properties.interval();
    }

    @EventListener(ApplicationReadyEvent.class)
    public synchronized void start() {
        if (started) {
            return;
        }
        started = true;
        if (!service.hasConsumer()) {
            log.warn("후원 확정 이벤트의 소비자가 없어 Outbox 전달을 보류한다");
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
            service.dispatch();
        } catch (RuntimeException ex) {
            // 이벤트별 실패는 서비스가 격리하고 기록한다. 여기에 오는 것은 예상하지 못한 오류다
            log.error("후원 확정 이벤트 전달 실행 실패: type={}", ex.getClass().getName());
        }
    }

    @PreDestroy
    public synchronized void stop() {
        if (executor != null) {
            executor.shutdown();
        }
    }
}
