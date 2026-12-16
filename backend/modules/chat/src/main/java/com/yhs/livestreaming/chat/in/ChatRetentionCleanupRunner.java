package com.yhs.livestreaming.chat.in;

import com.yhs.livestreaming.chat.app.ChatRetentionCleanupProperties;
import com.yhs.livestreaming.chat.app.ChatRetentionCleanupService;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.Trigger;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.scheduling.support.CronTrigger;
import org.springframework.stereotype.Component;

/**
 * 만료 삭제 예약 실행(CH-D050). 기동이 끝난 뒤 이 작업 전용 단일 스레드에 cron으로 예약한다. 삭제나 재시도 대기가 길어도 공용
 * 스케줄러(방송 자동 종료·접속 갱신 신호)를 막지 않는다. 다음 실행 시각은 앞 실행이 끝난 뒤 계산하므로 겹치지 않고, 놓친 실행을 쌓거나
 * 채우지 않는다. 실행기는 빈으로 등록하지 않아 스케줄러 빈 구성을 바꾸지 않는다.
 *
 * <p>종료(CH-D052 (5)): 스레드를 중단시켜 재시도 대기와 다음 묶음을 취소하고, 실행기가 끝나기를 최대 {@value #STOP_WAIT_SECONDS}초
 * 기다린다. 이 대기는 실행 중인 DB 트랜잭션의 결과를 보장하지 않는다. 그 안에 끝나지 않은 묶음은 뒤늦게 커밋될 수도, 연결이 닫혀 롤백될
 * 수도 있다. 묶음은 DELETE 한 문장의 트랜잭션이라 일부만 지워진 채 남지 않으며, 남은 대상은 다음 실행이 지운다.
 *
 * <p>켜고 끄는 값은 {@link ChatRetentionCleanupProperties#enabled()}만 본다. {@code @ConditionalOnProperty}는 문자열 {@code true}만 켜짐으로
 * 봐서, 설정 변환이 참으로 받는 {@code 1}·{@code on}·{@code yes}에서 조용히 돌지 않는다.
 */
@Component
class ChatRetentionCleanupRunner {

    private static final Logger log = LoggerFactory.getLogger(ChatRetentionCleanupRunner.class);
    private static final String THREAD_PREFIX = "chat-retention-";
    private static final int STOP_WAIT_SECONDS = 5;

    private final ChatRetentionCleanupService service;
    private final ChatRetentionCleanupProperties properties;
    private ThreadPoolTaskScheduler executor;

    ChatRetentionCleanupRunner(ChatRetentionCleanupService service, ChatRetentionCleanupProperties properties) {
        this.service = service;
        this.properties = properties;
    }

    static Trigger trigger(ChatRetentionCleanupProperties properties) {
        return new CronTrigger(properties.cron(), ChatRetentionCleanupProperties.ZONE);
    }

    @EventListener(ApplicationReadyEvent.class)
    public synchronized void start() {
        if (!properties.enabled() || executor != null) {
            return;
        }
        executor = new ThreadPoolTaskScheduler();
        executor.setPoolSize(1);
        executor.setThreadNamePrefix(THREAD_PREFIX);
        executor.setAwaitTerminationSeconds(STOP_WAIT_SECONDS);
        executor.initialize();
        executor.schedule(this::run, trigger(properties));
    }

    private void run() {
        try {
            service.cleanup();
        } catch (RuntimeException ex) {
            // 묶음 실패는 서비스가 처리한다. 여기에 오는 것은 예상하지 못한 오류다. 다음 예정 실행은 그대로 돈다
            log.error("chat retention cleanup run failed: error={}", ex.getClass().getName());
        }
    }

    @PreDestroy
    public synchronized void stop() {
        if (executor != null) {
            executor.shutdown();
        }
    }
}
