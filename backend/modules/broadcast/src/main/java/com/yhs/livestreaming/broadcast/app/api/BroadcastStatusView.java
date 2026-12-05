package com.yhs.livestreaming.broadcast.app.api;

import java.time.Instant;

/**
 * 방송 상태·소유 조회 결과(BC-D056). {@code reconnectDeadlineAt}은 INTERRUPTED일 때만 값이 있고 그 밖에는 null이다.
 */
public record BroadcastStatusView(long broadcastId, long ownerId, BroadcastState status, Instant reconnectDeadlineAt) {
}
