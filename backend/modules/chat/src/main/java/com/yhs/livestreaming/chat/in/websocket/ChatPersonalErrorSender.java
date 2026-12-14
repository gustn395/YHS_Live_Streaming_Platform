package com.yhs.livestreaming.chat.in.websocket;

import com.yhs.livestreaming.global.error.ErrorCode;
import java.util.UUID;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

/**
 * 개인 오류(CH-D022)를 보낸 WebSocket 연결 하나에만 보낸다. 대상은 서버가 관리하는 WebSocket sessionId다. 사용자 이름 인자와
 * {@code simpSessionId} 헤더에 같은 sessionId를 넣으면 Spring {@code DefaultUserDestinationResolver}가 사용자 이름 대신 그 세션 하나로
 * 대상을 정한다(spring-messaging 7.0.11에서 확인). 그래서 같은 회원·같은 로그인 세션의 다른 연결에는 가지 않는다. 클라이언트가 보낸
 * 사용자 이름·세션 헤더는 쓰지 않는다.
 */
@Component
class ChatPersonalErrorSender {

    static final String QUEUE = "/queue/errors";

    private final SimpMessagingTemplate messaging;

    ChatPersonalErrorSender(SimpMessagingTemplate messaging) {
        this.messaging = messaging;
    }

    /** @param clientMessageId 안전하게 얻지 못했으면 null */
    void send(String sessionId, ErrorCode code, UUID clientMessageId) {
        SimpMessageHeaderAccessor headers = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
        headers.setSessionId(sessionId);
        headers.setLeaveMutable(true);
        messaging.convertAndSendToUser(sessionId, QUEUE, new ChatPersonalError(code.code(), clientMessageId),
                headers.getMessageHeaders());
    }

    /** 개인 오류 본문. 내부 예외 메시지·SQL은 담지 않는다. */
    record ChatPersonalError(String code, UUID clientMessageId) {
    }
}
