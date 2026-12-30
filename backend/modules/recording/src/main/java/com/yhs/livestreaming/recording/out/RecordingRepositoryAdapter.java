package com.yhs.livestreaming.recording.out;

import com.yhs.livestreaming.recording.app.RecordingRepository;
import com.yhs.livestreaming.recording.domain.Recording;
import com.yhs.livestreaming.recording.domain.RecordingSegment;
import java.time.Clock;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Repository;

/** {@link RecordingRepository}의 JPA 구현. */
@Repository
public class RecordingRepositoryAdapter implements RecordingRepository {

    private final RecordingJpaRepository recordings;
    private final RecordingSegmentJpaRepository segments;
    private final Clock clock;

    public RecordingRepositoryAdapter(RecordingJpaRepository recordings, RecordingSegmentJpaRepository segments,
                                      Clock clock) {
        this.recordings = recordings;
        this.segments = segments;
        this.clock = clock;
    }

    @Override
    public void insertIfAbsent(Recording recording) {
        recordings.insertIfAbsent(recording, clock.instant());
    }

    @Override
    public Optional<Recording> findById(long id) {
        return recordings.findById(id);
    }

    @Override
    public Optional<Recording> findByBroadcastId(long broadcastId) {
        return recordings.findByBroadcastId(broadcastId);
    }

    @Override
    public Set<Long> findRecordedBroadcastIds(Collection<Long> broadcastIds) {
        return recordings.findRecordedBroadcastIds(broadcastIds);
    }

    @Override
    public Optional<Recording> findByStreamPathId(String streamPathId) {
        return recordings.findByStreamPathId(streamPathId);
    }

    @Override
    public Optional<Recording> lockByBroadcastId(long broadcastId) {
        return recordings.findByBroadcastIdForUpdate(broadcastId);
    }

    @Override
    public Optional<Recording> lockById(long id) {
        return recordings.findByIdForUpdate(id);
    }

    @Override
    public List<Recording> findOpen() {
        return recordings.findOpen();
    }

    @Override
    public List<RecordingSegment> findSegments(long recordingId) {
        return segments.findByRecordingIdOrderByStartOrder(recordingId);
    }

    @Override
    public RecordingSegment save(RecordingSegment segment) {
        return segments.save(segment);
    }
}
