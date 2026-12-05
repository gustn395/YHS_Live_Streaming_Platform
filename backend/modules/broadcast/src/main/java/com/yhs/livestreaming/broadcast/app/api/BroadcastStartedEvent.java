package com.yhs.livestreaming.broadcast.app.api;

import java.time.Instant;
import java.util.UUID;

/**
 * 최초 시작 알림(READY → LIVE, BC-T014·BC-D058). 상태 변경 트랜잭션 안에서 발행하며 소비자는 AFTER_COMMIT으로 구독한다(G-D019).
 * occurredAt은 저장한 시작 시각이다. 전달 보장·자동 재시도는 없다(BC-U06).
 */
public record BroadcastStartedEvent(UUID eventId, long broadcastId, long ownerId, UUID streamSessionId,
                                    Instant occurredAt) {
}
