package com.yhs.livestreaming.recording.out;

import com.yhs.livestreaming.recording.app.LateFile;
import com.yhs.livestreaming.recording.app.PostprocessRepository;
import com.yhs.livestreaming.recording.app.PostprocessRepository.Candidate;
import com.yhs.livestreaming.recording.app.ProcessOutcome;
import com.yhs.livestreaming.recording.domain.RecordingGap;
import com.yhs.livestreaming.recording.domain.TimelineEntry;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Repository;

/** {@link PostprocessRepository}의 JPA 구현. */
@Repository
public class PostprocessRepositoryAdapter implements PostprocessRepository {

    private final PostprocessJpaRepository results;
    private final RecordingTimelineJpaRepository timelines;
    private final RecordingGapJpaRepository gaps;

    public PostprocessRepositoryAdapter(PostprocessJpaRepository results, RecordingTimelineJpaRepository timelines,
                                        RecordingGapJpaRepository gaps) {
        this.results = results;
        this.timelines = timelines;
        this.gaps = gaps;
    }

    @Override
    public List<Candidate> findProcessable(Instant now) {
        return results.findProcessable(now);
    }

    @Override
    public List<Long> findProcessing() {
        return results.findProcessing();
    }

    @Override
    public List<LateFile> findLateFiles() {
        return results.findLateFiles();
    }

    @Override
    public List<TimelineEntry> findTimeline(long recordingId) {
        return timelines.findByRecordingIdOrderBySequence(recordingId);
    }

    @Override
    public List<RecordingGap> findGaps(long recordingId) {
        return gaps.findByRecordingId(recordingId);
    }

    @Override
    public void addGaps(List<RecordingGap> added) {
        gaps.saveAll(added);
    }

    @Override
    public boolean isResultFile(String relativePath) {
        return results.existsByRelativePath(relativePath);
    }

    @Override
    public void replaceResult(long recordingId, ProcessOutcome outcome) {
        results.deleteTimeline(recordingId);
        results.deleteGaps(recordingId);
        results.deleteResult(recordingId);
        results.save(outcome.result());
        timelines.saveAll(outcome.timeline());
        gaps.saveAll(outcome.gaps());
    }
}
