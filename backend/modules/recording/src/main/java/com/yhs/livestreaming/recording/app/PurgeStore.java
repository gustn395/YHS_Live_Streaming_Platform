package com.yhs.livestreaming.recording.app;

import com.yhs.livestreaming.recording.domain.Recording;
import com.yhs.livestreaming.recording.domain.RecordingResult;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 삭제 표시와 물리 정리의 DB 반영(RC-D069~RC-D073). 상태를 바꾸는 것은 녹화 행을 잠그고 현재 상태를 다시 보는 짧은
 * 트랜잭션이고, 파일과 Storage는 다루지 않는다. 정리는 삭제되거나 만료된 녹화에만 반영한다.
 */
@Component
public class PurgeStore {

    private static final Logger log = LoggerFactory.getLogger(PurgeStore.class);

    private final RecordingRepository recordings;
    private final UploadRepository uploads;
    private final PurgeRepository purges;
    private final ReplayRepository replays;
    private final TransactionTemplate transaction;
    private final Clock clock;

    public PurgeStore(RecordingRepository recordings, UploadRepository uploads, PurgeRepository purges,
                      ReplayRepository replays, PlatformTransactionManager transactions, Clock clock) {
        this.recordings = recordings;
        this.uploads = uploads;
        this.purges = purges;
        this.replays = replays;
        this.transaction = new TransactionTemplate(transactions);
        this.clock = clock;
    }

    // ---- 삭제 표시 ----

    /** @return 이미 지웠으면 false */
    public boolean delete(long recordingId) {
        return Boolean.TRUE.equals(transaction.execute(status ->
                delete(recordings.lockById(recordingId).orElseThrow(), "소유자가 다시보기를 지웠다")));
    }

    /** 방송이 삭제된 것을 확인했다. @return 이번에 지운 녹화 */
    public Optional<Long> deleteOfBroadcast(long broadcastId) {
        return transaction.execute(status -> recordings.lockByBroadcastId(broadcastId)
                .filter(recording -> delete(recording, "방송이 삭제돼 다시보기를 지웠다")).map(Recording::getId));
    }

    private boolean delete(Recording recording, String why) {
        String before = recording.getStatus() + (recording.getFailedStage() == null ? ""
                : "/" + recording.getFailedStage());
        if (!recording.delete(clock.instant())) {
            return false;
        }
        log.info("{}: recordingId={}, broadcastId={}, before={}", why, recording.getId(), recording.getBroadcastId(),
                before);
        return true;
    }

    // ---- 물리 정리 ----

    public List<PurgeTarget> findLocalTargets() {
        Instant now = clock.instant();
        return purges.findLocalTargets(now, now.minus(ReplayEligibility.RETENTION));
    }

    public List<PurgeTarget> findObjectTargets() {
        Instant now = clock.instant();
        return purges.findObjectTargets(now, now.minus(ReplayEligibility.RETENTION));
    }

    public boolean markLocalPurged(long recordingId) {
        return change(recordingId, recording -> recording.markLocalPurged(clock.instant()));
    }

    /**
     * 지울 객체를 장부에 모두 적고 돌려준다. 장부에 없던 결과의 객체도 먼저 옮긴다. 하위 자료를 지우면 이름을 알 수 없기 때문이다(RC-D073 (2)).
     */
    public Set<String> prepareObjects(long recordingId) {
        return transaction.execute(status -> {
            Recording recording = recordings.lockById(recordingId).orElseThrow();
            if (!ReplayEligibility.isRemovable(recording, clock.instant()) || !recording.isPurgeable()) {
                return Set.<String>of();
            }
            uploads.findResult(recordingId).filter(result -> result.getRelativePath() != null)
                    .ifPresent(result -> purges.adoptObject(keyOf(recording, result), recordingId, clock.instant()));
            return purges.findRemainingObjects(recordingId);
        });
    }

    private static String keyOf(Recording recording, RecordingResult result) {
        return result.getObjectKey() != null ? result.getObjectKey()
                : UploadJob.objectKeyOf(recording.getStreamPathId(), result.getProcessToken());
    }

    /** 로컬 파일과 객체가 모두 없는 것을 확인했으면 녹화 행과 장부만 남긴다. @return 남은 객체나 파일이 있으면 false */
    public boolean finish(long recordingId) {
        return change(recordingId, recording -> {
            if (!purges.findRemainingObjects(recordingId).isEmpty() || !recording.markPurged(clock.instant())) {
                return false;
            }
            purges.deleteDetails(recordingId);
            return true;
        });
    }

    public void localFailed(long recordingId) {
        change(recordingId, recording -> {
            recording.localPurgeFailed(clock.instant());
            log.warn("다시보기의 로컬 파일을 지우지 못해 다시 한다: recordingId={}, failures={}, next={}", recordingId,
                    recording.getLocalPurgeFailureCount(), recording.getLocalPurgeNextAt());
            return true;
        });
    }

    public void objectsFailed(long recordingId) {
        change(recordingId, recording -> {
            recording.objectPurgeFailed(clock.instant());
            log.warn("다시보기의 객체를 지우지 못해 다시 한다: recordingId={}, failures={}, next={}", recordingId,
                    recording.getObjectPurgeFailureCount(), recording.getObjectPurgeNextAt());
            return true;
        });
    }

    /** 로컬 정리를 마친 뒤 늦은 파일이 나타났다. @return 이미 정리할 차례면 false */
    public boolean again(long recordingId) {
        return change(recordingId, Recording::purgeAgain);
    }

    private boolean change(long recordingId, Predicate<Recording> change) {
        return Boolean.TRUE.equals(transaction.execute(status -> {
            Recording recording = recordings.lockById(recordingId).orElseThrow();
            return ReplayEligibility.isRemovable(recording, clock.instant()) && change.test(recording);
        }));
    }

    // ---- 방송의 삭제와 종료 시각 확인 ----

    public List<PurgeRepository.Unpurged> findUnpurged(long afterId, int limit) {
        return purges.findUnpurged(afterId, limit);
    }

    public boolean fillBroadcastEndedAt(long recordingId, Instant endedAt) {
        return Boolean.TRUE.equals(transaction.execute(status -> replays.fillBroadcastEndedAt(recordingId, endedAt)));
    }
}
