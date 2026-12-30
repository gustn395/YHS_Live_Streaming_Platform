package com.yhs.livestreaming.recording.app;

import com.yhs.livestreaming.recording.app.UploadException.Reason;
import com.yhs.livestreaming.recording.domain.RecordingSegment;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * 삭제되거나 만료된 녹화의 파일과 객체를 지운다(RC-D071~RC-D073). 로컬 파일과 객체는 서로를 기다리지 않고, 둘 다 없는 것을
 * 확인한 뒤에만 하위 자료를 지운다.
 *
 * <p>업로드 스레드에서만 부른다. 그래서 올리거나 되살리는 중인 객체와 겹치지 않는다. 한 차례에 하는 양을 정해 두어 업로드와 번갈아 한다
 * ({@link UploadService}). 실패하면 그 녹화만 DB에 적은 시각까지 미룬다.
 */
@Service
public class PurgeService {

    private static final Logger log = LoggerFactory.getLogger(PurgeService.class);
    private static final int TURN_SIZE = 20;
    private static final Duration TURN_TIME = Duration.ofMinutes(1);

    private enum Outcome { DONE, WAITING, FAILED }

    private final PurgeStore store;
    private final UploadStore uploads;
    private final RecordingRepository recordings;
    private final RecordingFiles files;
    private final ReplayStorage storage;
    private final LongSupplier nanos;
    /** 마감하지 않은 파일의 지난 모습. 녹화별로 둔다. */
    private final Map<Long, QuietFiles> quiet = new HashMap<>();
    private volatile boolean stopping;

    @Autowired
    public PurgeService(PurgeStore store, UploadStore uploads, RecordingRepository recordings, RecordingFiles files,
                        ReplayStorage storage) {
        this(store, uploads, recordings, files, storage, System::nanoTime);
    }

    PurgeService(PurgeStore store, UploadStore uploads, RecordingRepository recordings, RecordingFiles files,
                 ReplayStorage storage, LongSupplier nanos) {
        this.store = store;
        this.uploads = uploads;
        this.recordings = recordings;
        this.files = files;
        this.storage = storage;
        this.nanos = nanos;
    }

    /** 다음 녹화부터 시작하지 않는다. */
    public void stop() {
        stopping = true;
    }

    private boolean isOver(long started, int done) {
        return stopping || done >= TURN_SIZE || nanos.getAsLong() - started >= TURN_TIME.toNanos();
    }

    // ---- 로컬 파일 ----

    /** 로컬 파일 한 차례. Storage와 관계없이 하고 예외를 던지지 않는다. */
    public void purgeFiles() {
        try {
            List<PurgeTarget> targets = store.findLocalTargets();
            quiet.keySet().retainAll(targets.stream().map(PurgeTarget::recordingId).toList());
            long started = nanos.getAsLong();
            int done = 0;
            for (PurgeTarget target : targets) {
                if (isOver(started, done)) {
                    return;
                }
                if (purgeFiles(target) != Outcome.WAITING) {
                    done++; // 기다리는 녹화는 세지 않는다. 계속 자라는 파일이 다른 녹화를 막지 않는다
                }
            }
        } catch (RuntimeException ex) {
            log.warn("지운 다시보기의 로컬 파일을 정리하지 못했다(다시 한다): type={}", ex.getClass().getName());
        }
    }

    private Outcome purgeFiles(PurgeTarget target) {
        long id = target.recordingId();
        Outcome outcome;
        try {
            outcome = deleteFiles(target);
            if (outcome == Outcome.DONE) {
                store.markLocalPurged(id);
            }
        } catch (RuntimeException ex) {
            log.warn("로컬 정리 실패: recordingId={}, type={}", id, ex.getClass().getName());
            outcome = Outcome.FAILED;
        }
        if (outcome == Outcome.FAILED) {
            store.localFailed(id);
        }
        return outcome;
    }

    /** 등록된 것만이 아니라 폴더에 있는 것을 모두 지운다. 보류한 파일과 늦은 파일도 여기 있다. */
    private Outcome deleteFiles(PurgeTarget target) {
        long id = target.recordingId();
        FolderListing listing = files.list(target.streamPathId());
        if (!listing.readable()) {
            return Outcome.FAILED;
        }
        Map<String, RecordingSegment> closed = recordings.findSegments(id).stream().filter(RecordingSegment::isClosed)
                .collect(Collectors.toMap(RecordingSegment::getRelativePath, Function.identity()));
        QuietFiles looks = quiet.computeIfAbsent(id, unused -> new QuietFiles(nanos));
        boolean failed = false;
        boolean waiting = false;
        for (ObservedFile file : listing.files()) {
            String path = file.file().relativePath();
            RecordingSegment segment = closed.get(path);
            boolean isClosed = segment != null && segment.matches(file.sizeBytes(), file.modifiedAt());
            if (!isClosed && !looks.isQuiet(file)) {
                waiting = true;
                continue;
            }
            switch (files.delete(path, file.sizeBytes(), file.modifiedAt())) {
                case DELETED, MISSING -> { }
                case CHANGED -> waiting = true;
                case FAILED -> failed = true;
            }
        }
        failed |= !deleteResult(id);
        return failed ? Outcome.FAILED : waiting ? Outcome.WAITING : Outcome.DONE;
    }

    private boolean deleteResult(long recordingId) {
        Optional<String> path = uploads.findLocalResult(recordingId);
        if (path.isEmpty()) {
            return true;
        }
        FileLookup file = files.find(path.get());
        return switch (file.status()) {
            case MISSING -> true;
            case UNREADABLE, REJECTED -> false;
            case FOUND -> switch (files.delete(path.get(), file.sizeBytes(), file.modifiedAt())) {
                case DELETED, MISSING -> true;
                case CHANGED, FAILED -> false;
            };
        };
    }

    // ---- 객체 ----

    /**
     * 객체 한 차례. 한 녹화의 요청이 실패하면 그 녹화만 미루고 차례를 끝낸다. 시도하지 않은 녹화의 실패는 세지
     * 않는다. 접근은 되는데 한 객체의 삭제만 거절된 것도 그 녹화의 실패다. 업로드까지 멈추지 않는다.
     *
     * @throws UploadException 접근 확인에서 드러난 설정 오류. Storage를 쓰는 일을 모두 멈춰야 한다
     */
    public void purgeObjects() throws UploadException {
        List<PurgeTarget> targets = store.findObjectTargets();
        if (targets.isEmpty() || stopping) {
            return;
        }
        try {
            storage.checkAccess(); // 버킷이 없어도 객체가 없다고 답한다. 그 답을 지운 것으로 보지 않는다
        } catch (UploadException ex) {
            if (ex.getReason() == Reason.MISCONFIGURED) {
                throw ex;
            }
            return; // 어느 녹화도 시도하지 않았다. 업로드가 같은 장애를 만나면 기다리는 시간을 정한다
        }
        long started = nanos.getAsLong();
        int done = 0;
        for (PurgeTarget target : targets) {
            if (isOver(started, done)) {
                return;
            }
            done++;
            if (!purgeObjects(target)) {
                return;
            }
        }
    }

    /** @return 다음 녹화를 이어서 해도 되는지 */
    private boolean purgeObjects(PurgeTarget target) {
        long id = target.recordingId();
        try {
            boolean gone = true;
            for (String key : store.prepareObjects(id)) {
                gone &= deleteObject(id, key);
            }
            if (!gone) {
                store.objectsFailed(id);
            } else if (store.finish(id)) {
                log.info("지운 다시보기의 파일과 객체를 모두 정리했다: recordingId={}", id);
            }
            return true;
        } catch (UploadException ex) {
            log.warn("객체 정리 실패: recordingId={}, {}", id, ex.getMessage());
            store.objectsFailed(id);
            return false;
        } catch (RuntimeException ex) {
            log.warn("객체 정리 실패: recordingId={}, type={}", id, ex.getClass().getName());
            store.objectsFailed(id);
            return true;
        }
    }

    private boolean deleteObject(long recordingId, String key) throws UploadException {
        if (storage.find(key).isPresent()) {
            storage.delete(key);
            if (storage.find(key).isPresent()) {
                log.warn("삭제를 요청한 객체가 아직 있다: recordingId={}", recordingId);
                return false;
            }
        }
        uploads.markObjectDeleted(key);
        return true;
    }
}
