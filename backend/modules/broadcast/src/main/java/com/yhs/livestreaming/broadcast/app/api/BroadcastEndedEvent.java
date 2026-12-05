package com.yhs.livestreaming.broadcast.app.api;

import java.time.Instant;
import java.util.UUID;

/**
 * 명시적 종료 알림(LIVE·INTERRUPTED → ENDED, BC-T014·BC-D061). 상태 변경 트랜잭션 안에서 발행하며 소비자는 AFTER_COMMIT으로
 * 구독한다(G-D019). occurredAt은 저장한 종료 시각이다. streamSessionId는 종료 시점의 마지막(현재) 세션이며, <b>실제 미디어 송출이
 * 활성이라는 뜻이 아니다</b>(INTERRUPTED에서 종료되면 이미 끊긴 세션이다). 실제 송출 차단은 Streaming 책임이다(BC-D008). 전달
 * 보장·자동 재시도는 없다(BC-U06).
 */
public record BroadcastEndedEvent(UUID eventId, long broadcastId, long ownerId, UUID streamSessionId,
                                  Instant occurredAt) {
}
