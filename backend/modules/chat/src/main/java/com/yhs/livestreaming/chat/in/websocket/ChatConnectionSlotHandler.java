package com.yhs.livestreaming.chat.in.websocket;

import com.yhs.livestreaming.chat.in.websocket.ChatConnectionLimiter.Slot;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.WebSocketHandlerDecorator;

/**
 * 연결이 성립하면 핸드셰이크가 확보한 자리를 유지하고, 끝나면 반환한다(CH-D055 (5)). STOMP 처리 전체를 감싸므로 DISCONNECT·비정상 단절·서버
 * 종료·STOMP 처리 실패가 모두 {@code afterConnectionClosed}를 거친다.
 *
 * <p>자리가 없거나 이미 시간 초과로 반환된 연결은 1013으로 닫고 STOMP 처리기에 넘기지 않는다. 세지 않은 연결이 남으면 상한을 우회하게 된다.
 */
final class ChatConnectionSlotHandler extends WebSocketHandlerDecorator {

    ChatConnectionSlotHandler(WebSocketHandler delegate) {
        super(delegate);
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        Slot slot = slot(session);
        if (slot == null || !slot.establish()) {
            session.close(CloseStatus.SERVICE_OVERLOAD);
            return;
        }
        super.afterConnectionEstablished(session);
    }

    @Override
    public void handleMessage(WebSocketSession session, WebSocketMessage<?> message) throws Exception {
        if (accepted(session)) {
            super.handleMessage(session, message);
        }
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) throws Exception {
        if (accepted(session)) {
            super.handleTransportError(session, exception);
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus closeStatus) throws Exception {
        Slot slot = slot(session);
        if (slot == null) {
            return;
        }
        try {
            if (slot.isEstablished()) {
                super.afterConnectionClosed(session, closeStatus);
            }
        } finally {
            slot.release();
        }
    }

    private static boolean accepted(WebSocketSession session) {
        Slot slot = slot(session);
        return slot != null && slot.isEstablished();
    }

    private static Slot slot(WebSocketSession session) {
        return (Slot) session.getAttributes().get(ChatConnectionLimitInterceptor.SLOT);
    }
}
