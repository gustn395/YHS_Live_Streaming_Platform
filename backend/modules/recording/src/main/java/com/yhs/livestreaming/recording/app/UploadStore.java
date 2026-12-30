package com.yhs.livestreaming.recording.app;

import com.yhs.livestreaming.broadcast.app.api.BroadcastOverview;
import com.yhs.livestreaming.recording.domain.Inclusion;
import com.yhs.livestreaming.recording.domain.Recording;
import com.yhs.livestreaming.recording.domain.RecordingResult;
import com.yhs.livestreaming.recording.domain.RecordingSegment;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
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
        /** 결과가 무효가 됐거나 공개할 자격을 잃었다(방송 삭제·만료, 방송자 탈퇴). 이 결과의 객체는 아무도 쓰지 않는다. */
        UNUSED
    }

    /** 쓰지 않는 객체를 지우기 전에 두는 시간(RC-D064 (2)). */
    private static final Duration UNUSED_AGE = Duration.ofDays(7);

    private final RecordingRepository recordings;
    private final UploadRepository uploads;
    private final ReplayEligibility eligibility;
    private final TransactionTemplate transaction;
    private final Clock clock;

    public UploadStore(RecordingRepository recordings, UploadRepository uploads, ReplayEligibility eligibility,
                       PlatformTransactionManager transactions, Clock clock) {
        this.recordings = recordings;
        this.uploads = uploads;
        this.eligibility = eligibility;
        this.transaction = new TransactionTemplate(transactions);
        this.clock = clock;
    }

    public List<UploadJob> findUploadable() {
        return uploads.findUploadable();
    }

    public List<UploadJob> findUncleaned() {
        return uploads.findUncleaned();
    }

    /** 공개할 자격이 있는지. 아니면 올리지 않는다. */
    public boolean isWanted(UploadJob job) {
        return eligibility.isPublishable(job.broadcastId(), job.ownerId());
    }

    /** 업로드를 확인한 객체를 기록하고 공개한다. 예외로 끝나면 커밋됐는지 {@link #settle}로 확인한다. */
    public Publication publish(UploadJob job, String objectEtag) {
        return transaction.execute(status -> {
            Recording recording = recordings.lockById(job.recordingId()).orElseThrow();
            if (isPublishedBy(recording, job)) {
                return Publication.PUBLISHED;
            }
            Optional<BroadcastOverview> broadcast = eligibility.findPublishable(job.broadcastId(), job.ownerId());
            if (!recording.isPublishable(job.token()) || broadcast.isEmpty()) {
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
                .failUpload(job.token(), elapsedMs, clock.instant())));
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

    // ---- 객체 장부와 대사(RC-D064) ----

    /** 올리기 전에 적는다. 그래야 응답을 잃은 객체도 이 환경이 만든 것임을 안다. */
    public void recordObject(UploadJob job) {
        transaction.executeWithoutResult(status -> uploads.recordObject(job.objectKey(), job.recordingId(),
                clock.instant()));
    }

    /**
     * 지워도 되는 객체인지. 새 업로드는 늘 새 토큰의 이름을 쓰므로, 참이었던 것이 다시 쓰이는 일은 없다.
     *
     * @param objectModifiedAt Storage가 알려 준 시각. 장부의 시각과 함께 본다
     */
    public boolean isUnusedObject(String objectKey, Instant objectModifiedAt) {
        Instant limit = clock.instant().minus(UNUSED_AGE);
        return !objectModifiedAt.isAfter(limit) && uploads.isUnusedObject(objectKey, limit);
    }

    public void markObjectDeleted(String objectKey) {
        transaction.executeWithoutResult(status -> uploads.markObjectDeleted(objectKey, clock.instant()));
    }

    public List<UploadJob> findPublished() {
        return uploads.findPublished();
    }

    /** 사라진 객체를 다시 올려도 되는지: 지금도 이 결과로 공개돼 있고 공개할 자격이 있다. */
    public boolean isRestorable(UploadJob job) {
        return Boolean.TRUE.equals(transaction.execute(status -> isPublishedBy(
                recordings.lockById(job.recordingId()).orElseThrow(), job) && isWanted(job)));
    }

    /**
     * 다시 올린 객체를 반영한다. 올리는 동안 보류로 바뀌었어도 결과가 가리키는 객체라 둔다.
     *
     * @return 다시 올린 객체를 두어도 되는지. 아니면 지운다
     */
    public boolean confirmRestored(UploadJob job) {
        return Boolean.TRUE.equals(transaction.execute(status -> {
            recordings.lockById(job.recordingId()).orElseThrow();
            Optional<RecordingResult> result = uploads.findResult(job.recordingId())
                    .filter(found -> job.objectKey().equals(found.getObjectKey()));
            boolean keep = result.isPresent() && isWanted(job);
            if (keep) {
                result.get().objectFound();
            }
            return keep;
        }));
    }

    /** 되살릴 수 없는 객체를 기록한다. 공개 상태는 그대로다. @return 처음 기록했는지 */
    public boolean markObjectMissing(UploadJob job) {
        return Boolean.TRUE.equals(transaction.execute(status -> {
            if (!isPublishedBy(recordings.lockById(job.recordingId()).orElseThrow(), job)) {
                return false;
            }
            RecordingResult result = uploads.findResult(job.recordingId()).orElseThrow();
            boolean first = result.getObjectMissingAt() == null;
            result.markObjectMissing(clock.instant());
            return first;
        }));
    }

    /** 없다고 기록했지만 목록에 다시 보이는 것을 정정한다. */
    public void markObjectsFound(Set<String> present) {
        transaction.executeWithoutResult(status -> uploads.findMissingObjects().stream()
                .filter(result -> present.contains(result.getObjectKey())).forEach(RecordingResult::objectFound));
    }

    public long sumStoredBytes() {
        return uploads.sumStoredBytes();
    }
}
