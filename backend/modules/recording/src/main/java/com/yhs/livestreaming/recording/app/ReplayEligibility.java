package com.yhs.livestreaming.recording.app;

import com.yhs.livestreaming.broadcast.app.api.BroadcastInfoQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastOverview;
import com.yhs.livestreaming.member.app.api.MemberAccountStatus;
import com.yhs.livestreaming.member.app.api.MemberQueryApi;
import com.yhs.livestreaming.member.app.api.MemberSummary;
import com.yhs.livestreaming.recording.domain.Recording;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 다시보기로 공개할 수 있는 방송인지. 후처리, 업로드, 사라진 객체의 복구가 모두 이 판정을 쓴다.
 *
 * <p>조건은 조회({@link ReplayQueryService})의 공개 자격(RC-D080 (1))과 같다. 확인한 시점의 커밋된 값이 기준이고 회원이나 방송을 잠그지 않는다. 확인한
 * 뒤에 탈퇴나 삭제가 커밋되면 공개로 남을 수 있지만, 조회가 요청마다 다시 확인해 막는다(RC-D080 (8)).
 */
@Component
public class ReplayEligibility {

    private static final Logger log = LoggerFactory.getLogger(ReplayEligibility.class);
    /** 다시보기 보관 기간(RC-D013). */
    static final Duration RETENTION = Duration.ofDays(30);

    private final BroadcastInfoQueryApi broadcasts;
    private final MemberQueryApi members;
    /** 방송자가 없다고 이미 알린 방송. 업로드가 같은 녹화를 되풀이해 묻는다. */
    private final Set<Long> reportedMissing = ConcurrentHashMap.newKeySet();
    private final Clock clock;

    public ReplayEligibility(BroadcastInfoQueryApi broadcasts, MemberQueryApi members, Clock clock) {
        this.broadcasts = broadcasts;
        this.members = members;
        this.clock = clock;
    }

    /** 방송이 삭제되거나 만료되지 않았고 방송자가 탈퇴하지 않았는지. 조회하지 못하면 예외다. */
    public boolean isPublishable(long broadcastId, long ownerId) {
        return findPublishable(broadcastId, ownerId).isPresent();
    }

    /** 공개할 수 있는 방송. 없으면 공개하지 않는다. */
    Optional<BroadcastOverview> findPublishable(long broadcastId, long ownerId) {
        return broadcasts.findOverview(broadcastId).filter(broadcast -> !isExpired(broadcast.endedAt()))
                .filter(broadcast -> isOwnerPresent(broadcastId, ownerId));
    }

    private boolean isOwnerPresent(long broadcastId, long ownerId) {
        Optional<MemberSummary> owner = members.findById(ownerId);
        if (owner.isEmpty() && reportedMissing.add(broadcastId)) {
            log.error("녹화의 방송자를 찾을 수 없어 공개하지 않는다: broadcastId={}, ownerId={}", broadcastId,
                    ownerId);
        }
        return owner.filter(member -> member.accountStatus() != MemberAccountStatus.WITHDRAWN).isPresent();
    }

    /** 방송이 삭제되거나 만료되지 않았는지. 공개와 관계없는 파일 정리는 방송자의 탈퇴로 멈추지 않는다. */
    boolean isRetained(long broadcastId) {
        return broadcasts.findOverview(broadcastId).filter(broadcast -> !isExpired(broadcast.endedAt())).isPresent();
    }

    /** 파일과 객체를 지울 녹화인지: 삭제됐거나 만료됐다. 저장된 값만 본다. */
    static boolean isRemovable(Recording recording, Instant now) {
        return recording.isDeleted() || isExpired(recording.getBroadcastEndedAt(), now);
    }

    /** @param endedAt 끝나지 않았으면 null */
    boolean isExpired(Instant endedAt) {
        return isExpired(endedAt, clock.instant());
    }

    private static boolean isExpired(Instant endedAt, Instant now) {
        return endedAt != null && !now.isBefore(endedAt.plus(RETENTION));
    }
}
