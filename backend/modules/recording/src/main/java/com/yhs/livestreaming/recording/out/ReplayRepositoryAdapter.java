package com.yhs.livestreaming.recording.out;

import com.yhs.livestreaming.recording.app.ReplayRepository;
import com.yhs.livestreaming.recording.app.ReplayRow;
import com.yhs.livestreaming.recording.domain.TimelineEntry;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** {@link ReplayRepository}의 JPA 구현. */
@Repository
public class ReplayRepositoryAdapter implements ReplayRepository {

    private final ReplayJpaRepository replays;

    public ReplayRepositoryAdapter(ReplayJpaRepository replays) {
        this.replays = replays;
    }

    @Override
    public Page<ReplayRow> findPublished(Instant endedAfter, int page, int size) {
        return replays.findPublished(micros(endedAfter), PageRequest.of(page, size));
    }

    @Override
    public Page<ReplayRow> findPublishedByBroadcast(long broadcastId, Instant endedAfter, int page, int size) {
        return replays.findPublishedByBroadcast(broadcastId, micros(endedAfter), PageRequest.of(page, size));
    }

    @Override
    public Optional<ReplayRow> findPublishedById(long recordingId, Instant endedAfter) {
        return replays.findPublishedById(recordingId, micros(endedAfter));
    }

    @Override
    public List<TimelineEntry> findTimeline(long recordingId) {
        return replays.findTimeline(recordingId);
    }

    @Override
    public long findMaxUnfilledId() {
        return replays.findMaxUnfilledId();
    }

    @Override
    public List<Unfilled> findUnfilled(long afterId, long maxId, int limit) {
        return replays.findUnfilled(afterId, maxId, Limit.of(limit));
    }

    @Override
    public long countUnfilled() {
        return replays.countUnfilled();
    }

    @Override
    @Transactional
    public boolean fillBroadcastEndedAt(long recordingId, Instant endedAt) {
        return replays.fillBroadcastEndedAt(recordingId, micros(endedAt)) == 1;
    }

    /** 드라이버는 나노초를 반올림한다. 저장된 값은 마이크로초이므로 버려야 "하한보다 뒤"가 그대로 유지된다. */
    private static Instant micros(Instant instant) {
        return instant.truncatedTo(ChronoUnit.MICROS);
    }
}
