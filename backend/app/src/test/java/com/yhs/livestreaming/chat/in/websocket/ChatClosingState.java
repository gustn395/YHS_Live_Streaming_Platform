package com.yhs.livestreaming.chat.in.websocket;

import org.springframework.web.socket.WebSocketSession;

/** 통합 테스트가 서버 쪽 상태를 기다릴 수 있게, 연결이 ERROR 요청을 받아 종료를 기다리는 중인지 알려 준다. */
public final class ChatClosingState {

    private ChatClosingState() {
    }

    public static boolean closing(WebSocketSession session) {
        return ErrorThenCloseSession.closing(session);
    }
}
