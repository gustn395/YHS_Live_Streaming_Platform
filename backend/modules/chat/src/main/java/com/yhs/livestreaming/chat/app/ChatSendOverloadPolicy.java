package com.yhs.livestreaming.chat.app;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 서버가 밀렸을 때 새 전송을 받을지 정한다(CH-D062 (1)). 기다리는 전송 작업이 거부 기준 이상이면 받지 않고, 기준 아래로 내려오면 바로 다시 받는다.
 * 판정과 저장 사이에 다른 작업이 들어올 수 있으므로 대기 수의 엄격한 상한은 아니다. 최종 상한은 대기열 크기가 맡는다.
 *
 * <p>거부는 메시지마다 일어날 수 있어 WARN은 60초에 한 번만 남기고, 그동안 남기지 않은 건수를 다음 로그에 적는다.
 */
@Component
@EnableConfigurationProperties(ChatOutboundProperties.class)
public class ChatSendOverloadPolicy {

    private static final Logger log = LoggerFactory.getLogger(ChatSendOverloadPolicy.class);
    private static final Duration WARN_INTERVAL = Duration.ofSeconds(60);

    private final ChatDeliveryBacklog backlog;
    private final int rejectThreshold;
    private final Clock clock;
    private Instant quietUntil = Instant.MIN;
    private long suppressed;

    public ChatSendOverloadPolicy(ChatDeliveryBacklog backlog, ChatOutboundProperties properties, Clock clock) {
        this.backlog = backlog;
        this.rejectThreshold = properties.sendRejectThreshold();
        this.clock = clock;
    }

    boolean allows() {
        if (backlog.pendingDeliveries() < rejectThreshold) {
            return true;
        }
        warn();
        return false;
    }

    private void warn() {
        Instant now = clock.instant();
        long skipped;
        synchronized (this) {
            if (now.isBefore(quietUntil)) {
                suppressed++;
                return;
            }
            quietUntil = now.plus(WARN_INTERVAL);
            skipped = suppressed;
            suppressed = 0;
        }
        log.warn("채팅 전송 거부(사유=서버 과부하, 직전 창 억제 {}건)", skipped);
    }
}
