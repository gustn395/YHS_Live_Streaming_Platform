package com.yhs.livestreaming.chat.app;

import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import org.springframework.stereotype.Service;

/**
 * 채팅 Topic 구독 대상 확인(CH-D017 (1)). 방송 상태와 관계없이 있는 방송만 구독할 수 있다. 없는 방송과 삭제된 방송은
 * {@link BroadcastQueryApi#findStatus(long)}가 같이 비어 있으므로 같은 방식으로 거부된다.
 */
@Service
public class ChatSubscriptionService {

    private final BroadcastQueryApi broadcasts;

    public ChatSubscriptionService(BroadcastQueryApi broadcasts) {
        this.broadcasts = broadcasts;
    }

    public boolean isSubscribable(long broadcastId) {
        return broadcasts.findStatus(broadcastId).isPresent();
    }
}
