package com.yhs.livestreaming.architecture.fixture;

import com.yhs.livestreaming.chat.domain.ChatMessage;

/** 테스트 전용: 다른 모듈에서 채팅 메시지 엔티티를 참조하면 경계 규칙이 거부해야 한다. */
public class ForbiddenChatConsumer {

    public Long idOf(ChatMessage message) {
        return message.getId();
    }
}
