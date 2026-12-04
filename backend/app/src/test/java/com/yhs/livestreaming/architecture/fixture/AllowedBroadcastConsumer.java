package com.yhs.livestreaming.architecture.fixture;

import com.yhs.livestreaming.broadcast.app.api.BroadcastDeletedEvent;

/** 테스트 전용: 다른 모듈에서 공개 삭제 이벤트를 참조하는 것은 허용한다. */
public class AllowedBroadcastConsumer {

    public long broadcastId(BroadcastDeletedEvent event) {
        return event.broadcastId();
    }
}
