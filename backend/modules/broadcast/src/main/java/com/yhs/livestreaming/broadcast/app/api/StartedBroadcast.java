package com.yhs.livestreaming.broadcast.app.api;

import java.time.Instant;

/**
 * 시작한 적 있는 방송(BC-D080·BC-D082). 끝나지 않았으면 {@code endedAt}이 null이다. {@code streamPathId}는 송출 경로
 * 식별자(비밀 아님, BC-D006)이고 REST 응답에 내보내지 않는다(BC-D079).
 */
public record StartedBroadcast(long broadcastId, long ownerId, String streamPathId, Instant startedAt, Instant endedAt) {
}
