package com.yhs.livestreaming.broadcast.app.api;

import java.time.Instant;

/**
 * 방송 표시 정보(BC-D080·BC-D081). 시작 전이면 {@code startedAt}·{@code endedAt}이, 끝나지 않았으면 {@code endedAt}이 null이다.
 */
public record BroadcastOverview(long broadcastId, String title, Instant startedAt, Instant endedAt) {
}
