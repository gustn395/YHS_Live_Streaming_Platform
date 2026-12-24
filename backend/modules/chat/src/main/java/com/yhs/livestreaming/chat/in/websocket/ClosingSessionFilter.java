package com.yhs.livestreaming.chat.in.websocket;

import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageHandler;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.support.ExecutorChannelInterceptor;

/**
 * ERROR를 보내고 닫히는 중인 연결의 요청을 처리하지 않는다(CH-D070 (5)). 새로 받은 WebSocket 메시지는
 * {@link ChatSubProtocolWebSocketHandler}가 먼저 버린다. 여기서는 거부된 프레임과 한 메시지에 묶여 온 나머지 프레임(인가 검사 뒤)과, 이미
 * 대기열에 있던 요청(처리기에 넘기기 직전)을 막는다. 그때 이미 처리 중인 요청은 막지 못한다. DISCONNECT는 연결이 끝날 때 브로커가 구독을
 * 정리하는 신호라 그대로 보낸다.
 */
class ClosingSessionFilter implements ExecutorChannelInterceptor {

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        return blocked(message) ? null : message;
    }

    @Override
    public Message<?> beforeHandle(Message<?> message, MessageChannel channel, MessageHandler handler) {
        return blocked(message) ? null : message;
    }

    private static boolean blocked(Message<?> message) {
        return SimpMessageHeaderAccessor.getMessageType(message.getHeaders()) != SimpMessageType.DISCONNECT
                && ErrorThenCloseSession.closing(message);
    }
}
