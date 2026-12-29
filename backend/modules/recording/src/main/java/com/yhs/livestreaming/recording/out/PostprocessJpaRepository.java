package com.yhs.livestreaming.recording.out;

import com.yhs.livestreaming.recording.app.PostprocessRepository.Candidate;
import com.yhs.livestreaming.recording.domain.RecordingResult;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface PostprocessJpaRepository extends JpaRepository<RecordingResult, Long> {

    /** 조건은 {@code Recording.startProcessing}과 같다. 여기서 고른 뒤 잠그고 다시 확인한다. */
    @Query("""
            select new com.yhs.livestreaming.recording.app.PostprocessRepository$Candidate(r.id, r.broadcastId)
            from Recording r
            where r.status = com.yhs.livestreaming.recording.domain.RecordingStatus.RECORDING
                and r.ingestFinishedAt is not null and r.resultInvalidatedAt is null
                and (r.stopRequestedAt is null or r.stopConfigRemovedAt is not null)
                and exists (select 1 from RecordingSegment s where s.recordingId = r.id)
            order by r.ingestFinishedAt, r.id""")
    List<Candidate> findProcessable();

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
