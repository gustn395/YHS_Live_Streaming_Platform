package com.yhs.livestreaming.broadcast.app.api;

import java.time.Instant;
import java.util.UUID;

/**
 * 방송 논리 삭제 알림(BC-T014). 상태 변경 트랜잭션 안에서 발행하며 소비자는 AFTER_COMMIT으로 구독한다(G-D019).
 * READY 방송의 streamSessionId는 null이다. 전달 보장·자동 재시도는 없으며 실제 소비자는 BC-U06을 검토한다.
 */
public record BroadcastDeletedEvent(UUID eventId, long broadcastId, long ownerId, UUID streamSessionId,
                                    Instant occurredAt) {
}
