package com.yhs.livestreaming.recording.out;

import com.yhs.livestreaming.recording.domain.RecordingSegment;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

interface RecordingSegmentJpaRepository extends JpaRepository<RecordingSegment, Long> {

    List<RecordingSegment> findByRecordingIdOrderByStartOrder(long recordingId);
}
