package com.yhs.livestreaming.recording.out;

import com.yhs.livestreaming.recording.app.PublishObservationRepository;
import com.yhs.livestreaming.recording.domain.PublishObservation;
import java.util.List;
import org.springframework.stereotype.Repository;

/** {@link PublishObservationRepository}의 JPA 구현. */
@Repository
public class PublishObservationRepositoryAdapter implements PublishObservationRepository {

    private final PublishObservationJpaRepository observations;

    public PublishObservationRepositoryAdapter(PublishObservationJpaRepository observations) {
        this.observations = observations;
    }

    @Override
    public List<Watched> findOpen() {
        return observations.findOpen();
    }

    @Override
    public List<PublishObservation> findByRecording(long recordingId) {
        return observations.findByRecordingIdOrderById(recordingId);
    }

    /** 바로 반영한다. 앞 행을 끝낸 뒤에 새 행이 들어가야 열린 행이 하나라는 제약을 지킨다. */
    @Override
    public PublishObservation save(PublishObservation observation) {
        return observations.saveAndFlush(observation);
    }
}
