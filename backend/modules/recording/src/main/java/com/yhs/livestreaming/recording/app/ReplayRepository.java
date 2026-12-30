package com.yhs.livestreaming.recording.app;

import com.yhs.livestreaming.recording.domain.TimelineEntry;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;

/**
 * 공개 조회용 저장소. {@code endedAfter}는 방송 종료 시각의 하한(미포함)이다. 종료 시각을 아직 모르는 녹화는 어느 조회에도 나오지
 * 않는다(RC-D081 (2)).
 */
public interface ReplayRepository {

    /** 방송 종료 시각 내림차순, 같으면 녹화 ID 내림차순. */
    Page<ReplayRow> findPublished(Instant endedAfter, int page, int size);

    Page<ReplayRow> findPublishedByBroadcast(long broadcastId, Instant endedAfter, int page, int size);

    Optional<ReplayRow> findPublishedById(long recordingId, Instant endedAfter);

    /** 영상 위치 순서대로. */
    List<TimelineEntry> findTimeline(long recordingId);

    /** 종료 시각이 없는 공개 녹화. */
    record Unfilled(long recordingId, long broadcastId) {
    }

    /** 종료 시각이 없는 공개 녹화의 가장 큰 ID. 없으면 0. */
    long findMaxUnfilledId();

    /** ID가 {@code afterId}보다 크고 {@code maxId} 이하인 것을 ID 순서로. */
    List<Unfilled> findUnfilled(long afterId, long maxId, int limit);

    long countUnfilled();

    /** 비어 있을 때만 채운다. 이미 있으면 바꾸지 않고 false다. */
    boolean fillBroadcastEndedAt(long recordingId, Instant endedAt);
}
