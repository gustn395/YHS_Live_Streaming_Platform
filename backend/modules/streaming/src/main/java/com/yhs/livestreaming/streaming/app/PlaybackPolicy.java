package com.yhs.livestreaming.streaming.app;

import com.yhs.livestreaming.broadcast.app.api.BroadcastState;

/** 시청할 수 있는 방송 상태. 재생 주소 제공(ST-D031)과 MediaMTX read 허용(ST-D021)이 같은 기준을 쓴다. */
final class PlaybackPolicy {

    private PlaybackPolicy() {
    }

    static boolean isViewable(BroadcastState state) {
        return state == BroadcastState.LIVE || state == BroadcastState.INTERRUPTED;
    }
}
