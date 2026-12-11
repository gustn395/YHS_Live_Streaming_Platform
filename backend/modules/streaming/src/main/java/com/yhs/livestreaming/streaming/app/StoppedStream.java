package com.yhs.livestreaming.streaming.app;

import com.yhs.livestreaming.broadcast.app.api.BroadcastState;

/** 명시적 종료 결과(ST-D036). {@code mediaStopped}는 끊을 대상의 차단을 모두 확인했는지다. */
public record StoppedStream(long broadcastId, BroadcastState status, boolean mediaStopped) {
}
