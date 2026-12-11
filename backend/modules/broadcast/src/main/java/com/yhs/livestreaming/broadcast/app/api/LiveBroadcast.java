package com.yhs.livestreaming.broadcast.app.api;

import java.util.UUID;

/** Streaming 대사용 LIVE 방송(BC-D075). 방송과 지금 방송을 맡은 송출 세션만 준다. */
public record LiveBroadcast(long broadcastId, UUID activeStreamSessionId) {
}
