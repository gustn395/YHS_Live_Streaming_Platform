package com.yhs.livestreaming.streaming.app;

import com.yhs.livestreaming.broadcast.app.api.BroadcastState;

/** 재생 정보(ST-D031). {@code playbackUrl}은 시청할 수 없는 상태(READY·ENDED)면 null이다. */
public record StreamPlayback(long broadcastId, BroadcastState status, String playbackUrl) {
}
