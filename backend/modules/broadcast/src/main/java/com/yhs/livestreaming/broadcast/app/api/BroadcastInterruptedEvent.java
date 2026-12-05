package com.yhs.livestreaming.broadcast.app.api;

import java.time.Instant;
import java.util.UUID;

/**
 * 비정상 중단 알림(LIVE → INTERRUPTED, BC-T014·BC-D058). 상태 변경 트랜잭션 안에서 발행하며 소비자는 AFTER_COMMIT으로
 * 구독한다(G-D019). occurredAt은 저장한 중단 시각이고, 재연결 마감은 상태 조회로 얻는다. 전달 보장·자동 재시도는 없다(BC-U06).
 */
public record BroadcastInterruptedEvent(UUID eventId, long broadcastId, long ownerId, UUID streamSessionId,
                                        Instant occurredAt) {
}
