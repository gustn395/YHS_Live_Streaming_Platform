package com.yhs.livestreaming.recording.out;

import com.yhs.livestreaming.recording.app.PostprocessRepository;
import com.yhs.livestreaming.recording.app.PostprocessRepository.Candidate;
import com.yhs.livestreaming.recording.app.ProcessOutcome;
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
    public List<Candidate> findProcessable() {
        return results.findProcessable();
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
