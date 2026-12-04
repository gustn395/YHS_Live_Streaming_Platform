package com.yhs.livestreaming.architecture.fixture;

import com.yhs.livestreaming.broadcast.domain.Broadcast;

/** 테스트 전용: 다른 모듈에서 방송 엔티티를 참조하면 경계 규칙이 거부해야 한다. */
public class ForbiddenBroadcastConsumer {

    public String titleOf(Broadcast broadcast) {
        return broadcast.getTitle();
    }
}
