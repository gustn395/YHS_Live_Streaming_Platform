package com.yhs.livestreaming.chat.in.websocket;

import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.SubscribableChannel;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.messaging.SubProtocolWebSocketHandler;

/** 연결마다 {@link ErrorThenCloseSession}을 쓰는 STOMP 처리기(CH-D070). 그 밖의 동작은 Spring 기본 처리기와 같다. */
final class ChatSubProtocolWebSocketHandler extends SubProtocolWebSocketHandler {

    private final ChatSessionCloser closer;

    ChatSubProtocolWebSocketHandler(MessageChannel inbound, SubscribableChannel outbound, ChatSessionCloser closer) {
        super(inbound, outbound);
        this.closer = closer;
    }

    @Override
    protected WebSocketSession decorateSession(WebSocketSession session) {
        return ErrorThenCloseSession.decorate(session, getSendTimeLimit(), getSendBufferSizeLimit(), closer);
    }

    /** 닫히는 중인 연결이 보낸 것은 버린다. 채널의 {@link ClosingSessionFilter}보다 앞이라 인가 검사(세션·방송 조회)도 하지 않는다. */
    @Override
    public void handleMessage(WebSocketSession session, WebSocketMessage<?> message) throws Exception {
        if (!ErrorThenCloseSession.closing(session)) {
            super.handleMessage(session, message);
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus closeStatus) throws Exception {
        ErrorThenCloseSession.connectionClosed(session);
        super.afterConnectionClosed(session, closeStatus);
    }
}
