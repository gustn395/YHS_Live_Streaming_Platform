package com.yhs.livestreaming.recording.out;

import com.yhs.livestreaming.recording.domain.RecordingGap;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

interface RecordingGapJpaRepository extends JpaRepository<RecordingGap, Long> {

    List<RecordingGap> findByRecordingId(long recordingId);
}
