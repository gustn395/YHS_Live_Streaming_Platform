package com.yhs.livestreaming.chat.in.websocket;

import com.yhs.livestreaming.chat.app.ChatPresenceService;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;

/**
 * WebSocket 세션이 끝나면 접속 상태에서 뺀다(CH-D045 (4)). 브로커가 처리한 DISCONNECT({@link ChatPresenceInterceptor})와 겹치지만, 그
 * 메시지가 브로커까지 가지 못해도 끝난 연결이 남아 계속 갱신되지 않게 한다. 두 번 불려도 된다.
 */
@Component
class ChatPresenceSessionListener {

    private final ChatPresenceService presence;

    ChatPresenceSessionListener(ChatPresenceService presence) {
        this.presence = presence;
    }

    @EventListener
    void onDisconnect(SessionDisconnectEvent event) {
        presence.ended(ChatPresenceInterceptor.connection(event.getMessage().getHeaders()));
    }
}
