package com.yhs.livestreaming.architecture.fixture;

import com.yhs.livestreaming.chat.app.api.archfixture.PublicChatContract;

/** 테스트 전용: chat의 공개 패키지는 다른 모듈이 참조할 수 있다. */
public class AllowedChatConsumer {

    public long countOf(PublicChatContract chat, long broadcastId) {
        return chat.messageCount(broadcastId);
    }
}
