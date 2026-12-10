package com.yhs.livestreaming.broadcast.app.api;

import java.time.Instant;

/**
 * 방송 상태·소유 조회 결과(BC-D056·BC-D073). {@code reconnectDeadlineAt}은 INTERRUPTED일 때만 값이 있고 그 밖에는 null이다.
 * {@code streamPathId}는 송출 경로 식별자(비밀 아님, BC-D006)이고 Streaming의 경로 확인에만 쓴다. REST 응답에 내보내지 않는다.
 */
public record BroadcastStatusView(long broadcastId, long ownerId, BroadcastState status, Instant reconnectDeadlineAt,
                                  String streamPathId) {
}
