package com.yhs.livestreaming.chat.in.websocket;

import java.util.Map;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.support.ChannelInterceptor;

/**
 * 연결이 끝났다는 표시를 그 WebSocket 세션의 속성에 단다(CH-D067). 표시는 인바운드 채널에 DISCONNECT가 들어올 때(처리기에 넘기기 전)
 * 단다. 연결이 어떻게 끝나든(정상 DISCONNECT, 비정상 종료, heartbeat 끊김) 소켓이 닫히면 Spring이 세션을 정리하면서 DISCONNECT를 인바운드로
 * 보내고, 브로커는 그 DISCONNECT로 그 세션의 구독을 모두 지운다. 이 마지막 정리보다 표시가 항상 먼저 달리므로, 그 뒤에 처리된 추가는 표시를
 * 보고 건너뛴다.
 *
 * <p>마지막 정리 전에 다른 정리가 먼저 올 수 있다. 클라이언트가 보낸 DISCONNECT(이것도 표시한다), 그리고 heartbeat 끊김 때 브로커가 인바운드
 * DISCONNECT 없이 바로 하는 전체 해제(표시 없음)다. 그 사이에 처리된 추가는 등록되지만 마지막 정리가 지운다.
 *
 * <p>세션 속성은 서버가 핸드셰이크 때 만든 세션 상태이고 세션과 함께 사라지므로, 끝난 세션 ID를 따로 보관하지 않는다.
 */
class SessionEndMarker implements ChannelInterceptor {

    /** 세션 속성 이름. 값은 {@link Boolean#TRUE}. */
    private static final String ENDED = SessionEndMarker.class.getName() + ".ENDED";

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        if (SimpMessageHeaderAccessor.getMessageType(message.getHeaders()) == SimpMessageType.DISCONNECT) {
            Map<String, Object> session = SimpMessageHeaderAccessor.getSessionAttributes(message.getHeaders());
            if (session != null) {
                session.put(ENDED, Boolean.TRUE);
            }
        }
        return message;
    }

    /** 그 메시지의 세션에 종료 표시가 있는지. 세션 속성이 없는 메시지는 표시가 없는 것으로 본다. */
    static boolean ended(Message<?> message) {
        Map<String, Object> session = SimpMessageHeaderAccessor.getSessionAttributes(message.getHeaders());
        return session != null && Boolean.TRUE.equals(session.get(ENDED));
    }
}
