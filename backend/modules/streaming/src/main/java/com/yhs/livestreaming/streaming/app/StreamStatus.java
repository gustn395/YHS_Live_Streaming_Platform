package com.yhs.livestreaming.streaming.app;

import com.yhs.livestreaming.broadcast.app.api.BroadcastState;

/** 송출 상태(ST-D032). {@code publishConfirmed}는 DB의 유효 송출 세션이 ACTIVE인지만 뜻한다(실제 연결·재생 가능 보장 아님). */
public record StreamStatus(long broadcastId, BroadcastState status, boolean publishConfirmed) {
}
