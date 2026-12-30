package com.yhs.livestreaming.recording.app;

import com.yhs.livestreaming.broadcast.app.api.BroadcastInfoQueryApi;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.springframework.stereotype.Component;

/**
 * 다시보기로 공개할 수 있는 방송인지. 후처리, 업로드, 사라진 객체의 복구가 모두 이 판정을 쓴다.
 *
 * <p>아직 탈퇴 회원을 보지 않는다. 조회 API가 정하는 공개 자격과 같아야 하므로, RC-BE-07과 합칠 때 여기에 조건을 더한다(RC-D066 (2)).
 */
@Component
public class ReplayEligibility {

    /** 다시보기 보관 기간(RC-D013). */
    private static final Duration RETENTION = Duration.ofDays(30);

    private final BroadcastInfoQueryApi broadcasts;
    private final Clock clock;

    public ReplayEligibility(BroadcastInfoQueryApi broadcasts, Clock clock) {
        this.broadcasts = broadcasts;
        this.clock = clock;
    }

    /** 삭제되거나 만료되지 않았는지. 조회하지 못하면 예외다. */
    public boolean isPublishable(long broadcastId) {
        return broadcasts.findOverview(broadcastId).filter(broadcast -> !isExpired(broadcast.endedAt())).isPresent();
    }

    /** @param endedAt 끝나지 않았으면 null */
    boolean isExpired(Instant endedAt) {
        return endedAt != null && !clock.instant().isBefore(endedAt.plus(RETENTION));
    }
}
