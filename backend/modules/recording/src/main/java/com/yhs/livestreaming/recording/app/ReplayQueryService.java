package com.yhs.livestreaming.recording.app;

import com.yhs.livestreaming.broadcast.app.api.BroadcastInfoQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastOverview;
import com.yhs.livestreaming.global.paging.PageArgs;
import com.yhs.livestreaming.member.app.api.MemberAccountStatus;
import com.yhs.livestreaming.member.app.api.MemberQueryApi;
import com.yhs.livestreaming.member.app.api.MemberSummary;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 다시보기 공개 조회(RC-D080). 공개 상태와 만료는 SQL로 거르고, 나중에 바뀔 수 있는 방송 삭제와 방송자 탈퇴는 조회할 때마다 두 모듈의 공개
 * 계약으로 확인한다. 계약 조회가 실패하면 예외를 그대로 올린다. 빈 결과로 바꾸지 않는다. 비로그인으로 부를 수 있다.
 */
@Service
public class ReplayQueryService {

    private static final Logger log = LoggerFactory.getLogger(ReplayQueryService.class);
    static final int DEFAULT_SIZE = 20;
    /** 두 계약의 일괄 조회 한도와 같아 한 페이지에 한 번씩만 묻는다. */
    static final int MAX_SIZE = 100;

    private final ReplayRepository replays;
    private final BroadcastInfoQueryApi broadcasts;
    private final MemberQueryApi members;
    private final Clock clock;

    public ReplayQueryService(ReplayRepository replays, BroadcastInfoQueryApi broadcasts, MemberQueryApi members,
                              Clock clock) {
        this.replays = replays;
        this.broadcasts = broadcasts;
        this.members = members;
        this.clock = clock;
    }

    /**
     * 최근에 끝난 방송부터 한 페이지.
     *
     * @param page 0 이상, 없으면 0
     * @param size 1~100, 없으면 20
     */
    @Transactional(readOnly = true)
    public ReplayPage list(Integer page, Integer size) {
        PageArgs args = PageArgs.of(page, size, DEFAULT_SIZE, MAX_SIZE);
        Page<ReplayRow> found = replays.findPublished(endedAfter(), args.page(), args.size());
        return toPage(found, args, visible(found.getContent()));
    }

    /** 방송 하나의 다시보기. 방송이 없거나 삭제됐으면 404이고, 볼 것이 없으면 빈 목록이다. */
    @Transactional(readOnly = true)
    public ReplayPage listByBroadcast(long broadcastId, Integer page, Integer size) {
        PageArgs args = PageArgs.of(page, size, DEFAULT_SIZE, MAX_SIZE);
        BroadcastOverview broadcast = broadcasts.findOverview(broadcastId)
                .orElseThrow(RecordingErrorCode.BROADCAST_NOT_FOUND::toException);
        Page<ReplayRow> found = replays.findPublishedByBroadcast(broadcastId, endedAfter(), args.page(), args.size());
        return toPage(found, args, visible(found.getContent(), Map.of(broadcastId, broadcast)));
    }

    @Transactional(readOnly = true)
    public ReplayDetail get(long recordingId) {
        return new ReplayDetail(getVisible(recordingId), replays.findTimeline(recordingId));
    }

    /** 지금 볼 수 없는 것은 이유를 구분하지 않고 404다. */
    @Transactional(readOnly = true)
    public Replay getVisible(long recordingId) {
        return replays.findPublishedById(recordingId, endedAfter()).map(row -> visible(List.of(row))).stream()
                .flatMap(List::stream).findFirst().orElseThrow(RecordingErrorCode.NOT_FOUND::toException);
    }

    /** 종료 시각이 이보다 뒤인 방송만 아직 만료되지 않았다. */
    private Instant endedAfter() {
        return clock.instant().minus(ReplayEligibility.RETENTION);
    }

    private static ReplayPage toPage(Page<ReplayRow> found, PageArgs args, List<Replay> items) {
        return new ReplayPage(items, args.page(), args.size(), found.getTotalElements(), found.getTotalPages());
    }

    private List<Replay> visible(List<ReplayRow> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        Set<Long> ids = rows.stream().map(ReplayRow::broadcastId).collect(Collectors.toSet());
        return visible(rows, broadcasts.findOverviews(ids).stream()
                .collect(Collectors.toMap(BroadcastOverview::broadcastId, Function.identity())));
    }

    /** @param overviews 삭제된 방송은 들어 있지 않다 */
    private List<Replay> visible(List<ReplayRow> rows, Map<Long, BroadcastOverview> overviews) {
        List<ReplayRow> remaining = rows.stream().filter(row -> overviews.containsKey(row.broadcastId())).toList();
        if (remaining.isEmpty()) {
            return List.of();
        }
        Set<Long> ownerIds = remaining.stream().map(ReplayRow::ownerId).collect(Collectors.toSet());
        Map<Long, MemberSummary> owners = members.findAllByIds(ownerIds).stream()
                .collect(Collectors.toMap(MemberSummary::memberId, Function.identity()));
        List<Replay> visible = new ArrayList<>();
        for (ReplayRow row : remaining) {
            MemberSummary owner = owners.get(row.ownerId());
            if (owner == null) {
                log.error("다시보기의 방송자를 찾을 수 없어 공개하지 않는다: recordingId={}, ownerId={}", row.recordingId(),
                        row.ownerId());
            } else if (owner.accountStatus() != MemberAccountStatus.WITHDRAWN) {
                BroadcastOverview broadcast = overviews.get(row.broadcastId());
                visible.add(new Replay(row, broadcast.title(), broadcast.startedAt(), owner.nickname()));
            }
        }
        return visible;
    }
}
