package com.yhs.livestreaming.chat.in;

import com.yhs.livestreaming.broadcast.app.api.BroadcastDeletedEvent;
import com.yhs.livestreaming.chat.app.ChatPresenceService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 방송 삭제가 커밋되면 그 방송의 접속 집계를 멈춘다(CH-D047 (4)). 연결은 끊지 않는다. 방송을 커밋한 스레드에서 실행되므로 로컬 상태만
 * 바꾸고 저장소를 기다리지 않으며, 실패를 방송 명령의 호출자에게 전파하지 않는다. 이벤트를 놓치면 다음 갱신의 존재 확인이 대신한다.
 */
@Component
class ChatPresenceBroadcastListener {

    private static final Logger log = LoggerFactory.getLogger(ChatPresenceBroadcastListener.class);

    private final ChatPresenceService presence;

    ChatPresenceBroadcastListener(ChatPresenceService presence) {
        this.presence = presence;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void onDeleted(BroadcastDeletedEvent event) {
        try {
            presence.broadcastDeleted(event.broadcastId());
        } catch (RuntimeException failure) {
            log.warn("chat presence cleanup failed after commit: broadcastId={}, eventId={}, error={}",
                    event.broadcastId(), event.eventId(), failure.getClass().getSimpleName());
        }
    }
}
