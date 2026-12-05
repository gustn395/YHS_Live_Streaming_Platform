package com.yhs.livestreaming.broadcast.app.api;

import java.time.Instant;
import java.util.UUID;

/**
 * 재연결 알림(INTERRUPTED → LIVE, BC-T014·BC-D061). 상태 변경 트랜잭션 안에서 발행하며 소비자는 AFTER_COMMIT으로 구독한다(G-D019).
 * streamSessionId는 재연결된 새 세션이다. occurredAt은 재연결 판정(마감 비교)에 쓴 것과 같은 시각이며 DB에는 따로 저장하지 않는다
 * (BC-D058 "저장한 시각"의 예외). 전달 보장·자동 재시도는 없다(BC-U06).
 */
public record BroadcastResumedEvent(UUID eventId, long broadcastId, long ownerId, UUID streamSessionId,
                                    Instant occurredAt) {
}
