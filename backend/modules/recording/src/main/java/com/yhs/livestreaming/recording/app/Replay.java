package com.yhs.livestreaming.recording.app;

import java.time.Instant;

/**
 * 지금 볼 수 있는 다시보기.
 *
 * @param startedAt 방송을 시작한 시각
 */
public record Replay(ReplayRow row, String title, Instant startedAt, String ownerNickname) {

    public boolean isPartial() {
        return row.stopReason() != null;
    }

    public Instant expiresAt() {
        return row.broadcastEndedAt().plus(ReplayEligibility.RETENTION);
    }
}
