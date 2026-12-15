package com.yhs.livestreaming.chat.app;

import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.chat.app.ChatPresenceTracker.Connection;
import com.yhs.livestreaming.chat.app.ChatPresenceTracker.Registrations;
import com.yhs.livestreaming.global.error.BusinessException;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 채팅 접속 상태의 변경 알림과 접속자 수 조회(CH-D044~CH-D048). 변경 알림은 로컬 상태만 바꾸고 바로 돌아오며, 저장소 반영은
 * {@link ChatPresenceSynchronizer}가 뒤에서 한다. 저장소 장애는 채팅 연결·구독·전송에 영향을 주지 않는다.
 */
@Service
public class ChatPresenceService {

    private static final Logger log = LoggerFactory.getLogger(ChatPresenceService.class);

    private final ChatPresenceTracker tracker;
    private final ChatPresenceSynchronizer synchronizer;
    private final ChatPresenceStore store;
    private final BroadcastQueryApi broadcasts;

    ChatPresenceService(ChatPresenceTracker tracker, ChatPresenceSynchronizer synchronizer, ChatPresenceStore store,
                        BroadcastQueryApi broadcasts) {
        this.tracker = tracker;
        this.synchronizer = synchronizer;
        this.store = store;
        this.broadcasts = broadcasts;
    }

    /** 브로커가 구독을 처리한 뒤 부른다. 실제로 등록된 구독만 센다. */
    public void subscribed(Connection connection, String subscriptionId, long broadcastId, Registrations registrations) {
        signal(tracker.subscribed(connection, subscriptionId, broadcastId, registrations));
    }

    /** 브로커가 방송 Topic이 아닌 구독(개인 오류 큐)을 처리한 뒤 부른다. 같은 ID를 쓰는 Topic 구독을 잘못 세지 않게 한다. */
    public void subscribedElsewhere(Connection connection, String subscriptionId, Registrations registrations) {
        signal(tracker.subscribedElsewhere(connection, subscriptionId, registrations));
    }

    /** 브로커가 구독 해제를 처리한 뒤 부른다. */
    public void unsubscribed(Connection connection, String subscriptionId, Registrations registrations) {
        signal(tracker.unsubscribed(connection, subscriptionId, registrations));
    }

    /** 연결이 끝났다. 여러 번 불러도 된다. 그 뒤에 온 구독 알림은 무시된다. */
    public void ended(Connection connection) {
        signal(tracker.ended(connection));
    }

    /** 방송이 삭제됐다. 연결은 그대로 두고 기록만 지운다(CH-D047 (4)). */
    public void broadcastDeleted(long broadcastId) {
        if (tracker.stopTracking(broadcastId)) {
            synchronizer.markChanged(broadcastId);
        }
    }

    /** 추적 중인 방송의 기록 갱신을 요청하고 바로 돌아온다. */
    public void requestRefresh() {
        synchronizer.requestRefresh();
    }

    /** 채팅 접속자 수. 방송 상태와 관계없이 실제 값이고, 저장소를 읽지 못하면 값이 null이다. */
    public ChatConnectionCount count(long broadcastId) {
        if (broadcasts.findStatus(broadcastId).isEmpty()) {
            throw new BusinessException(ChatErrorCode.BROADCAST_NOT_FOUND,
                    ChatErrorCode.BROADCAST_NOT_FOUND.detail());
        }
        try {
            return new ChatConnectionCount(broadcastId, store.count(broadcastId));
        } catch (ChatPresenceUnavailableException unavailable) {
            log.warn("chat presence count unavailable: broadcastId={}, reason={}", broadcastId,
                    unavailable.failureType());
            return new ChatConnectionCount(broadcastId, null);
        }
    }

    private void signal(Set<Long> changedBroadcasts) {
        changedBroadcasts.forEach(synchronizer::markChanged);
    }
}
