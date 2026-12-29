package com.yhs.livestreaming.recording.out;

import com.yhs.livestreaming.recording.app.PublishObservationRepository.Watched;
import com.yhs.livestreaming.recording.domain.PublishObservation;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface PublishObservationJpaRepository extends JpaRepository<PublishObservation, Long> {

    @Query("""
            select new com.yhs.livestreaming.recording.app.PublishObservationRepository$Watched(o, r.streamPathId)
            from PublishObservation o join Recording r on r.id = o.recordingId
            where o.endReason is null and (r.ingestFinishedAt is null
                or o.reception <> com.yhs.livestreaming.recording.domain.PublishObservation$Reception.ABSENT) order by o.id""")
    List<Watched> findOpen();

    List<PublishObservation> findByRecordingIdOrderById(long recordingId);
}
