package com.yhs.livestreaming.recording.app;

import com.yhs.livestreaming.recording.app.PublishObservationRepository.Watched;
import com.yhs.livestreaming.recording.domain.PublishObservation;
import com.yhs.livestreaming.recording.domain.PublishObservation.Reception;
import com.yhs.livestreaming.recording.domain.PublishObservation.Sighting;
import com.yhs.livestreaming.recording.domain.Recording;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 송출 관찰의 저장(RC-D040·RC-D048). 한 회차를 짧은 트랜잭션 하나로 반영한다. 녹화 행은 잠그지 않고, 앞선 관찰은 매번 DB에서 읽어 Backend가
 * 재시작해도 이어진다.
 */
@Component
public class PublishObservationStore {

    private final RecordingRepository recordings;
    private final PublishObservationRepository observations;
    private final TransactionTemplate transaction;

    public PublishObservationStore(RecordingRepository recordings, PublishObservationRepository observations,
                                   PlatformTransactionManager transactions) {
        this.recordings = recordings;
        this.observations = observations;
        this.transaction = new TransactionTemplate(transactions);
    }

    public void record(PathListing listing) {
        transaction.executeWithoutResult(status -> {
            Set<Long> watched = new HashSet<>();
            for (Watched open : observations.findOpen()) {
                watched.add(open.observation().getRecordingId());
                advance(open.observation(), open.streamPathId(), listing);
            }
            for (Recording recording : recordings.findOpen()) {
                Sighting sighting = listing.publishing().get(recording.getStreamPathId());
                // 중지 설정만 남은 녹화는 수집이 끝나 더 관찰하지 않는다
                if (recording.getIngestFinishedAt() != null || watched.contains(recording.getId())
                        || listing.unknown().contains(recording.getStreamPathId())) {
                    continue;
                }
                observations.save(sighting != null ? PublishObservation.first(recording.getId(), sighting)
                        : PublishObservation.absent(recording.getId(), listing.observedAt()));
            }
        });
    }

    private void advance(PublishObservation open, String streamPathId, PathListing listing) {
        if (listing.unknown().contains(streamPathId)) {
            return; // 보지 못한 것과 같다. 다음 확인까지의 간격으로 드러난다
        }
        Sighting sighting = listing.publishing().get(streamPathId);
        PublishObservation next;
        if (sighting != null) {
            next = open.next(sighting, listing.mediaStartedAt()).orElse(null);
        } else if (open.getReception() == Reception.ABSENT) {
            next = open.stillAbsent(listing.observedAt()).orElse(null);
        } else {
            open.disappear(listing.observedAt(), listing.mediaStartedAt());
            next = PublishObservation.absent(open.getRecordingId(), listing.observedAt());
        }
        observations.save(open);
        if (next != null) {
            observations.save(next);
        }
    }

    public List<PublishObservation> findByRecording(long recordingId) {
        return observations.findByRecording(recordingId);
    }
}
