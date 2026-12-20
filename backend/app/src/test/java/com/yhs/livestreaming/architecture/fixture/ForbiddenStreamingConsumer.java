package com.yhs.livestreaming.architecture.fixture;

import com.yhs.livestreaming.streaming.domain.StreamSession;

/** 테스트 전용: 다른 모듈에서 송출 세션 엔티티를 참조하면 경계 규칙이 거부해야 한다(G-D015, RF-02). */
public class ForbiddenStreamingConsumer {

    public Object idOf(StreamSession session) {
        return session.getId();
    }
}
