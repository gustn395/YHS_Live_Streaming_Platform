package com.yhs.livestreaming.chat.in;

import com.yhs.livestreaming.broadcast.app.api.BroadcastDeletedEvent;
import com.yhs.livestreaming.broadcast.app.api.BroadcastEndedEvent;
import com.yhs.livestreaming.broadcast.app.api.BroadcastInterruptedEvent;
import com.yhs.livestreaming.broadcast.app.api.BroadcastResumedEvent;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStartedEvent;
import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.chat.app.ChatBroadcastNoticePublisher;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 방송 이벤트를 커밋 뒤에 받아 채팅 구독자 알림으로 바꾼다(CH-D028~CH-D032, G-D019). 방송을 커밋한 스레드에서 실행된다.
 *
 * <ul>
 *   <li>이벤트가 뜻하는 상태와 {@code occurredAt}을 그대로 알린다. 커밋 직후라도 상태를 다시 조회하지 않는다(CH-D029).</li>
 *   <li>트랜잭션 없이 발행된 이벤트와 롤백된 이벤트는 받지 않는다({@code fallbackExecution}을 켜지 않는다).</li>
 *   <li>발행 실패는 여기서 격리해 방송 명령의 호출자에게 전파하지 않는다. 재시도하지 않고 추적 ID만 남긴다(CH-D032).</li>
 *   <li>방송이 삭제돼도 메시지·연결은 건드리지 않는다(CH-D030·CH-D031).</li>
 * </ul>
 */
@Component
class ChatBroadcastEventListener {

    private static final Logger log = LoggerFactory.getLogger(ChatBroadcastEventListener.class);

    private final ChatBroadcastNoticePublisher notices;

    ChatBroadcastEventListener(ChatBroadcastNoticePublisher notices) {
        this.notices = notices;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void onStarted(BroadcastStartedEvent event) {
        isolated(event, event.broadcastId(), event.eventId(), () -> notices.publishStatusChanged(event.broadcastId(),
                BroadcastState.LIVE, event.occurredAt()));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void onInterrupted(BroadcastInterruptedEvent event) {
        isolated(event, event.broadcastId(), event.eventId(), () -> notices.publishStatusChanged(event.broadcastId(),
                BroadcastState.INTERRUPTED, event.occurredAt()));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void onResumed(BroadcastResumedEvent event) {
        isolated(event, event.broadcastId(), event.eventId(), () -> notices.publishStatusChanged(event.broadcastId(),
                BroadcastState.LIVE, event.occurredAt()));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void onEnded(BroadcastEndedEvent event) {
        isolated(event, event.broadcastId(), event.eventId(), () -> notices.publishStatusChanged(event.broadcastId(),
                BroadcastState.ENDED, event.occurredAt()));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void onDeleted(BroadcastDeletedEvent event) {
        isolated(event, event.broadcastId(), event.eventId(),
                () -> notices.publishDeleted(event.broadcastId(), event.occurredAt()));
    }

    private static void isolated(Object event, long broadcastId, UUID eventId, Runnable publish) {
        try {
            publish.run();
        } catch (RuntimeException failure) { // 예외 메시지에 내부 정보가 섞일 수 있어 남기지 않는다
            log.warn("chat broadcast notice failed after commit: broadcastId={}, eventId={}, event={}", broadcastId,
                    eventId, event.getClass().getSimpleName());
        }
    }
}
