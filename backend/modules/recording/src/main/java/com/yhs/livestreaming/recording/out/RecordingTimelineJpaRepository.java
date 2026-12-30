package com.yhs.livestreaming.recording.out;

import com.yhs.livestreaming.recording.domain.TimelineEntry;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

interface RecordingTimelineJpaRepository extends JpaRepository<TimelineEntry, Long> {

    List<TimelineEntry> findByRecordingIdOrderBySequence(long recordingId);
}
