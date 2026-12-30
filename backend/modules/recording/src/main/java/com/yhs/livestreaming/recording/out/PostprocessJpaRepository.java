package com.yhs.livestreaming.recording.out;

import com.yhs.livestreaming.recording.app.LateFile;
import com.yhs.livestreaming.recording.app.PostprocessRepository.Candidate;
import com.yhs.livestreaming.recording.domain.RecordingResult;
import java.time.Instant;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface PostprocessJpaRepository extends JpaRepository<RecordingResult, Long> {

    /** 조건은 {@code Recording.startProcessing}과 같다. 여기서 고른 뒤 잠그고 다시 확인한다. */
    @Query("""
            select new com.yhs.livestreaming.recording.app.PostprocessRepository$Candidate(r.id, r.broadcastId,
                r.ownerId)
            from Recording r
            where (r.status = com.yhs.livestreaming.recording.domain.RecordingStatus.RECORDING
                    or r.status = com.yhs.livestreaming.recording.domain.RecordingStatus.FAILED
                        and (r.failureCount = 0 or r.nextRetryAt <= :now))
                and r.ingestFinishedAt is not null and r.publishedAt is null
                and (r.stopRequestedAt is null or r.stopConfigRemovedAt is not null)
                and exists (select 1 from RecordingSegment s where s.recordingId = r.id)
            order by case when r.status = com.yhs.livestreaming.recording.domain.RecordingStatus.RECORDING
                and r.failureCount = 0 then 0 else 1 end, r.ingestFinishedAt, r.id""")
    List<Candidate> findProcessable(@Param("now") Instant now);

    @Query("""
            select r.id from Recording r
            where r.status = com.yhs.livestreaming.recording.domain.RecordingStatus.PROCESSING order by r.id""")
    List<Long> findProcessing();

    @Query("""
            select new com.yhs.livestreaming.recording.app.LateFile(r.id, r.broadcastId, r.streamPathId, s)
            from Recording r join RecordingSegment s on s.recordingId = r.id
            where r.status = com.yhs.livestreaming.recording.domain.RecordingStatus.PUBLISHED
                and r.boundaryState = com.yhs.livestreaming.recording.domain.BoundaryState.NOT_REQUESTED
                and s.registeredAfterPublish = true and s.closedAt is not null and s.lateCheckedAt is null
            order by s.id""")
    List<LateFile> findLateFiles();

    boolean existsByRelativePath(String relativePath);

    @Modifying
    @Query("delete from RecordingResult r where r.recordingId = :recordingId")
    void deleteResult(@Param("recordingId") long recordingId);

    @Modifying
    @Query("delete from TimelineEntry t where t.recordingId = :recordingId")
    void deleteTimeline(@Param("recordingId") long recordingId);

    @Modifying
    @Query("delete from RecordingGap g where g.recordingId = :recordingId")
    void deleteGaps(@Param("recordingId") long recordingId);
}
