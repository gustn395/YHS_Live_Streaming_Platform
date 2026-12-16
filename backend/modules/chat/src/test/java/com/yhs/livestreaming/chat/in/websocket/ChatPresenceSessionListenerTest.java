package com.yhs.livestreaming.chat.in.websocket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.yhs.livestreaming.chat.app.ChatPresenceService;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;

/** CH-T027(종료 몫): 세션 종료 이벤트만 와도 구독 처리가 쓰는 것과 같은 연결 객체를 끝낸다(CH-D045 (4)). */
class ChatPresenceSessionListenerTest {

    @Test
    void sessionEndEndsTheSameConnectionTheInterceptorUses() {
        ChatPresenceService presence = mock(ChatPresenceService.class);
        Map<String, Object> attributes = new ConcurrentHashMap<>();
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.DISCONNECT);
        accessor.setSessionId("s-1");
        accessor.setSessionAttributes(attributes);
        Message<byte[]> message = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());

        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.registerBean(ChatPresenceService.class, () -> presence);
            context.register(ChatPresenceSessionListener.class);
            context.refresh();
            context.publishEvent(new SessionDisconnectEvent(this, message, "s-1", CloseStatus.NO_CLOSE_FRAME));
        }

        assertThat(attributes).hasSize(1);
        verify(presence).ended(ChatPresenceInterceptor.connection(message.getHeaders()));
    }
}
