package com.yhs.livestreaming.recording.out;

import com.yhs.livestreaming.recording.app.ReplayRepository.Unfilled;
import com.yhs.livestreaming.recording.app.ReplayRow;
import com.yhs.livestreaming.recording.domain.Recording;
import com.yhs.livestreaming.recording.domain.TimelineEntry;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** 공개 조회와 종료 시각 채우기. 상태는 부분 인덱스 조건과 맞도록 리터럴이다. */
interface ReplayJpaRepository extends Repository<Recording, Long> {

    String ROW = """
            select new com.yhs.livestreaming.recording.app.ReplayRow(r.id, r.broadcastId, r.ownerId,
                r.broadcastEndedAt, s.durationMs, r.stopReason, s.objectKey)""";
    /** 무효가 된 작업의 결과는 쓰지 않는다. */
    String VISIBLE = """
             from Recording r join RecordingResult s on s.recordingId = r.id and s.processToken = r.processToken
            where r.status = com.yhs.livestreaming.recording.domain.RecordingStatus.PUBLISHED
                and r.broadcastEndedAt > :endedAfter""";
    String UNFILLED = """
             from Recording r
            where r.status = com.yhs.livestreaming.recording.domain.RecordingStatus.PUBLISHED
                and r.broadcastEndedAt is null""";

    @Query(value = ROW + VISIBLE + " order by r.broadcastEndedAt desc, r.id desc",
            countQuery = "select count(r)" + VISIBLE)
    Page<ReplayRow> findPublished(@Param("endedAfter") Instant endedAfter, Pageable pageable);

    @Query(value = ROW + VISIBLE + " and r.broadcastId = :broadcastId order by r.broadcastEndedAt desc, r.id desc",
            countQuery = "select count(r)" + VISIBLE + " and r.broadcastId = :broadcastId")
    Page<ReplayRow> findPublishedByBroadcast(@Param("broadcastId") long broadcastId,
                                             @Param("endedAfter") Instant endedAfter, Pageable pageable);

    @Query(ROW + VISIBLE + " and r.id = :id")
    Optional<ReplayRow> findPublishedById(@Param("id") long id, @Param("endedAfter") Instant endedAfter);

    @Query("select t from TimelineEntry t where t.recordingId = :recordingId order by t.sequence")
    List<TimelineEntry> findTimeline(@Param("recordingId") long recordingId);

    @Query("select coalesce(max(r.id), 0)" + UNFILLED)
    long findMaxUnfilledId();

    @Query("select new com.yhs.livestreaming.recording.app.ReplayRepository$Unfilled(r.id, r.broadcastId)" + UNFILLED
            + " and r.id > :afterId and r.id <= :maxId order by r.id")
    List<Unfilled> findUnfilled(@Param("afterId") long afterId, @Param("maxId") long maxId, Limit limit);

    @Query("select count(r)" + UNFILLED)
    long countUnfilled();

    @Modifying
    @Query("update Recording r set r.broadcastEndedAt = :endedAt where r.id = :id and r.broadcastEndedAt is null")
    int fillBroadcastEndedAt(@Param("id") long id, @Param("endedAt") Instant endedAt);
}
