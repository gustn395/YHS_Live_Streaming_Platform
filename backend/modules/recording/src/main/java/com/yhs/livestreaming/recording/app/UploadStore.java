package com.yhs.livestreaming.recording.app;

import com.yhs.livestreaming.broadcast.app.api.BroadcastInfoQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastOverview;
import com.yhs.livestreaming.recording.domain.Inclusion;
import com.yhs.livestreaming.recording.domain.Recording;
import com.yhs.livestreaming.recording.domain.RecordingSegment;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 공개 전환과 로컬 정리의 DB 반영(RC-D051·RC-D054). 모두 짧은 트랜잭션이고 파일과 Storage는 다루지 않는다. */
@Component
public class UploadStore {

    /** 공개 전환의 결과. */
    public enum Publication {
        /** 이 결과가 공개됐다. */
        PUBLISHED,
        /** 아직 공개하지 않았지만 결과는 유효하다. 객체를 지우면 안 된다. */
        PENDING,
        /** 결과가 무효가 됐거나 방송이 삭제·만료됐다. 이 결과의 객체는 아무도 쓰지 않는다. */
        UNUSED
    }

    /** 다시보기 보관 기간(RC-D013). */
    static final Duration RETENTION = Duration.ofDays(30);

    private final RecordingRepository recordings;
    private final UploadRepository uploads;
    private final BroadcastInfoQueryApi broadcasts;
    private final TransactionTemplate transaction;
    private final Clock clock;

    public UploadStore(RecordingRepository recordings, UploadRepository uploads, BroadcastInfoQueryApi broadcasts,
                       PlatformTransactionManager transactions, Clock clock) {
        this.recordings = recordings;
        this.uploads = uploads;
        this.broadcasts = broadcasts;
        this.transaction = new TransactionTemplate(transactions);
        this.clock = clock;
    }

    public List<UploadJob> findUploadable() {
        return uploads.findUploadable();
    }

    public List<UploadJob> findUncleaned() {
        return uploads.findUncleaned();
    }

    /** 삭제되거나 만료되지 않은 방송인지. 아니면 올리지 않는다. */
    public boolean isWanted(UploadJob job) {
        return isWanted(broadcasts.findOverview(job.broadcastId()));
    }

    private boolean isWanted(Optional<BroadcastOverview> broadcast) {
        return broadcast.isPresent() && (broadcast.get().endedAt() == null
                || clock.instant().isBefore(broadcast.get().endedAt().plus(RETENTION)));
    }

    /** 업로드를 확인한 객체를 기록하고 공개한다. 예외로 끝나면 커밋됐는지 {@link #settle}로 확인한다. */
    public Publication publish(UploadJob job, String objectEtag) {
        return transaction.execute(status -> {
            Recording recording = recordings.lockById(job.recordingId()).orElseThrow();
            if (isPublishedBy(recording, job)) {
                return Publication.PUBLISHED;
            }
            Optional<BroadcastOverview> broadcast = broadcasts.findOverview(job.broadcastId());
            if (!recording.isPublishable(job.token()) || !isWanted(broadcast)) {
                return Publication.UNUSED;
            }
            uploads.findResult(job.recordingId()).orElseThrow().storedAs(job.objectKey(), objectEtag);
            recording.publish(job.token(), broadcast.get().endedAt(), clock.instant());
            return Publication.PUBLISHED;
        });
    }

    /** 행을 잠가 진행 중인 공개 전환이 끝나기를 기다린 뒤 판정한다. */
    public Publication settle(UploadJob job) {
        return transaction.execute(status -> judge(recordings.lockById(job.recordingId()).orElseThrow(), job));
    }

    private Publication judge(Recording recording, UploadJob job) {
        if (isPublishedBy(recording, job)) {
            return Publication.PUBLISHED;
        }
        return recording.isPublishable(job.token()) && isWanted(job) ? Publication.PENDING : Publication.UNUSED;
    }

    private static boolean isPublishedBy(Recording recording, UploadJob job) {
        return recording.isPublished() && job.token().equals(recording.getProcessToken());
    }

    public boolean fail(UploadJob job, long elapsedMs) {
        return Boolean.TRUE.equals(transaction.execute(status -> recordings.lockById(job.recordingId()).orElseThrow()
                .failUpload(job.token(), elapsedMs)));
    }

    /**
     * 공개한 녹화의 원본 가운데 지워도 되는 것(RC-D054 (4)). 공개 전에 등록된 포함 대상은 모두 후처리가 판정을 끝낸 것이다. 그 뒤에 등록됐다면
     * 결과가 무효가 돼 공개되지 않았다.
     */
    public List<RecordingSegment> findCleanable(UploadJob job) {
        return transaction.execute(status -> {
            Recording recording = recordings.findById(job.recordingId()).orElseThrow();
            return isPublishedBy(recording, job) ? recordings.findSegments(recording.getId()).stream()
                    .filter(segment -> !segment.isRegisteredAfterPublish()
                            && recording.inclusionOf(segment) == Inclusion.INCLUDED).toList()
                    : List.<RecordingSegment>of();
        });
    }

    public void markCleaned(UploadJob job) {
        transaction.executeWithoutResult(status -> {
            if (isPublishedBy(recordings.lockById(job.recordingId()).orElseThrow(), job)) {
                uploads.findResult(job.recordingId()).orElseThrow().markLocalCleaned(clock.instant());
            }
        });
    }

    public long sumStoredBytes() {
        return uploads.sumStoredBytes();
    }
}
