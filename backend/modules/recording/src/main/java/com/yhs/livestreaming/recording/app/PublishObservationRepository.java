package com.yhs.livestreaming.recording.app;

import com.yhs.livestreaming.recording.domain.PublishObservation;
import java.util.List;

public interface PublishObservationRepository {

    record Watched(PublishObservation observation, String streamPathId) {
    }

    /** 끝나지 않은 관찰. 녹화마다 많아야 하나다. 수집이 끝난 녹화는 아직 끝을 확인하지 못한 연결만 있다. */
    List<Watched> findOpen();

    /** 관찰한 순서대로. */
    List<PublishObservation> findByRecording(long recordingId);

    PublishObservation save(PublishObservation observation);
}
