package com.yhs.livestreaming.recording.app;

import com.yhs.livestreaming.recording.app.UploadException.Reason;
import com.yhs.livestreaming.recording.app.UploadStore.Publication;
import com.yhs.livestreaming.recording.domain.MultipartDigest;
import com.yhs.livestreaming.recording.domain.RecordingSegment;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * 후처리를 마친 결과를 하나씩 올려 공개하고 로컬 파일을 지운다(RC-W06). 한 스레드에서만 부른다. 파일과 Storage를 다루는 동안에는 트랜잭션도 행
 * 잠금도 없다.
 *
 * <p>다시 시도할지는 여기서만 정한다. Storage 클라이언트는 요청을 되풀이하지 않는다. "업로드 중" 상태가 없으므로 어디서 죽어도 다음 기동이
 * 처음부터 다시 하고, 이미 올라간 객체는 확인해 재사용한다. 기다리는 시간은 메모리에만 있어 재시작하면 바로 다시 한다(RC-D053).
 */
@Service
public class UploadService {

    private static final Logger log = LoggerFactory.getLogger(UploadService.class);
    private static final Duration FIRST_WAIT = Duration.ofMinutes(1);
    private static final Duration LONGEST_WAIT = Duration.ofMinutes(30);
    private static final Duration SWEEP_INTERVAL = Duration.ofDays(1);
    /** 객체를 확인하지 못했거나 파일을 지우지 못해 정리를 미룬 녹화를 다시 보는 간격. */
    private static final Duration CLEAN_WAIT = Duration.ofMinutes(10);

    private final UploadStore store;
    private final ReplayStorage storage;
    private final RecordingFiles files;
    private final LongSupplier nanos;
    private volatile boolean stopping;

    /** 이때까지 아무 요청도 하지 않는다. 기다리지 않으면 null이다. */
    private Long pausedUntil;
    private Duration nextWait = FIRST_WAIT;
    private boolean misconfigured;
    private Long nextSweep;
    /** 마지막으로 실패한 때. 하나가 계속 실패해도 다른 녹화를 먼저 올린다. */
    private final Map<Long, Long> failedAt = new HashMap<>();
    private final Map<Long, Long> cleanAfter = new HashMap<>();
    /** 공개한 객체가 없거나 다르다고 이미 알린 녹화. */
    private final Set<Long> reportedMissing = new HashSet<>();

    @Autowired
    public UploadService(UploadStore store, ReplayStorage storage, RecordingFiles files) {
        this(store, storage, files, System::nanoTime);
    }

    UploadService(UploadStore store, ReplayStorage storage, RecordingFiles files, LongSupplier nanos) {
        this.store = store;
        this.storage = storage;
        this.files = files;
        this.nanos = nanos;
    }

    /** 남은 정리를 하고, 기다리는 결과를 모두 올린다. */
    public void tick() {
        if (stopping || !storage.isConfigured() || pausedUntil != null && nanos.getAsLong() - pausedUntil < 0) {
            return;
        }
        pausedUntil = null;
        try {
            if (misconfigured) {
                storage.checkAccess(); // 아직 고치지 않았으면 이 요청 하나로 끝난다
            }
            if (nextSweep == null || nanos.getAsLong() - nextSweep >= 0) {
                int aborted = storage.abortUnfinished();
                nextSweep = nanos.getAsLong() + SWEEP_INTERVAL.toNanos();
                if (aborted > 0) {
                    log.info("끝나지 않은 업로드를 취소했다: count={}", aborted);
                }
            }
            cleanAll();
            uploadAll();
            if (!stopping) {
                succeeded();
            }
        } catch (UploadException ex) {
            pause(ex.getReason(), ex.getMessage());
        } catch (RuntimeException ex) {
            pause(Reason.TEMPORARY, "DB 등 내부 오류: " + ex.getClass().getName());
        }
    }

    /** 보내던 조각을 끊고 새로 시작하지 않는다. */
    public void stop() {
        stopping = true;
    }

    private void succeeded() {
        nextWait = FIRST_WAIT;
        if (misconfigured) {
            misconfigured = false;
            log.info("다시보기 Storage에 다시 연결됐다");
        }
    }

    private void pause(Reason reason, String message) {
        if (reason == Reason.CANCELLED) {
            return;
        }
        if (reason == Reason.MISCONFIGURED) {
            pausedUntil = nanos.getAsLong() + LONGEST_WAIT.toNanos();
            if (!misconfigured) {
                misconfigured = true;
                log.error("다시보기 Storage 설정을 확인해야 한다. 업로드를 멈추고 {}분마다 확인한다: {}", LONGEST_WAIT.toMinutes(),
                        message);
            }
            return;
        }
        pausedUntil = nanos.getAsLong() + nextWait.toNanos();
        log.warn("업로드를 {}분 뒤에 다시 한다: reason={}, {}", nextWait.toMinutes(), reason, message);
        Duration doubled = nextWait.multipliedBy(2);
        nextWait = doubled.compareTo(LONGEST_WAIT) > 0 ? LONGEST_WAIT : doubled;
    }

    // ---- 업로드와 공개 ----

    /** 하나를 올리는 데 몇 분이 걸릴 수 있어 매번 대상을 다시 읽는다. */
    private void uploadAll() throws UploadException {
        Set<Long> tried = new HashSet<>();
        while (!stopping) {
            Optional<UploadJob> next = store.findUploadable().stream()
                    .filter(job -> !tried.contains(job.recordingId()))
                    .min(Comparator.comparing(job -> failedAt.getOrDefault(job.recordingId(), Long.MIN_VALUE)));
            if (next.isEmpty()) {
                failedAt.keySet().retainAll(tried);
                return;
            }
            UploadJob job = next.get();
            tried.add(job.recordingId());
            try {
                if (store.isWanted(job)) {
                    upload(job);
                }
                failedAt.remove(job.recordingId());
            } catch (UploadException | RuntimeException ex) {
                failedAt.put(job.recordingId(), nanos.getAsLong());
                throw ex;
            }
        }
    }

    private void upload(UploadJob job) throws UploadException {
        long started = nanos.getAsLong();
        if (job.sha256() == null) {
            fail(job, started, "검증할 때의 해시가 없다(이전 버전의 Backend가 만든 결과)");
            return;
        }
        FileLookup local = files.find(job.relativePath());
        if (local.status() == FileLookup.Status.UNREADABLE) {
            throw new UploadException(Reason.UNREADABLE, "녹화 폴더를 읽지 못했다");
        }
        if (!local.isFound() || local.sizeBytes() != job.sizeBytes()) {
            fail(job, started, "로컬 결과가 없거나 크기가 다르다: " + local.status());
            return;
        }
        Optional<StoredObject> existing = storage.find(job.objectKey());
        StoredObject expected;
        try (InputStream content = files.open(job.relativePath())) {
            expected = existing.isPresent() ? digest(job, content)
                    : storage.upload(job.objectKey(), content, job.sizeBytes(), job.sha256(), () -> stopping);
        } catch (IOException ex) {
            throw new UploadException(Reason.UNREADABLE, "로컬 결과를 읽지 못했다", ex);
        } catch (UploadException ex) {
            if (ex.getReason() == Reason.CHANGED) {
                fail(job, started, ex.getMessage());
                return;
            }
            throw ex;
        }
        Optional<StoredObject> stored = existing.isPresent() ? existing : storage.find(job.objectKey());
        if (!stored.equals(Optional.of(expected))) {
            fail(job, started, "Storage의 객체가 로컬 결과와 다르다(지우지 않는다)");
            return;
        }
        publish(job, expected, existing.isEmpty(), started);
    }

    /** 이미 있는 객체와 견줄 값을 로컬 결과에서 구한다. 내용이 후처리 검증 때와 같은지도 함께 본다. */
    private StoredObject digest(UploadJob job, InputStream content) throws IOException, UploadException {
        MultipartDigest digest = new MultipartDigest();
        byte[] buffer = new byte[MultipartDigest.PART_SIZE];
        for (int read = content.readNBytes(buffer, 0, buffer.length); read > 0;
                read = content.readNBytes(buffer, 0, buffer.length)) {
            digest.add(buffer, read);
            if (stopping) {
                throw new UploadException(Reason.CANCELLED, "취소됐다");
            }
        }
        if (digest.size() != job.sizeBytes() || !digest.sha256().equals(job.sha256())) {
            throw new UploadException(Reason.CHANGED, "로컬 결과가 후처리 검증 때와 다르다");
        }
        return new StoredObject(digest.size(), digest.etag());
    }

    /**
     * @param created 이번 실행이 만든 객체인지. 재사용한 객체는 쓰지 않게 돼도 바로 지우지 않는다(RC-D056 (3))
     */
    private void publish(UploadJob job, StoredObject object, boolean created, long started) throws UploadException {
        Publication result;
        try {
            result = store.publish(job, object.etag());
        } catch (RuntimeException ex) {
            log.warn("공개 전환이 불확실하다: recordingId={}, type={}", job.recordingId(), ex.getClass().getName());
            result = store.settle(job); // 이것도 실패하면 아무것도 지우지 않고 나중에 DB가 말하는 대로 이어서 한다
        }
        switch (result) {
            case PUBLISHED -> {
                log.info("다시보기를 공개했다: recordingId={}, bytes={}, reused={}, elapsedMs={}", job.recordingId(),
                        object.sizeBytes(), !created, elapsedMs(started));
                clean(job, object);
            }
            case PENDING -> throw new UploadException(Reason.TEMPORARY, "공개를 저장하지 못했다. 올린 객체는 다시 쓴다");
            case UNUSED -> {
                log.info("올리는 동안 결과가 무효가 됐거나 방송이 삭제·만료됐다: recordingId={}, created={}", job.recordingId(),
                        created);
                if (created) {
                    storage.delete(job.objectKey());
                }
            }
        }
    }

    private void fail(UploadJob job, long started, String why) {
        if (store.fail(job, elapsedMs(started))) {
            log.error("올릴 수 없는 결과를 실패로 남긴다(재처리는 RC-BE-06): recordingId={}, {}", job.recordingId(), why);
        }
    }

    private long elapsedMs(long started) {
        return (nanos.getAsLong() - started) / 1_000_000;
    }

    // ---- 로컬 정리(RC-D054) ----

    private void cleanAll() throws UploadException {
        for (UploadJob job : store.findUncleaned()) {
            Long after = cleanAfter.get(job.recordingId());
            if (stopping) {
                return;
            }
            if (after == null || nanos.getAsLong() - after >= 0) {
                clean(job, new StoredObject(job.sizeBytes(), job.objectEtag()));
            }
        }
    }

    /** Storage의 일시 장애나 DB 오류는 그 녹화의 정리만 미루고 다른 녹화는 계속한다. 설정 오류처럼 그 밖의 이유는 위로 넘긴다. */
    private void clean(UploadJob job, StoredObject object) throws UploadException {
        try {
            deleteLocal(job, object);
        } catch (UploadException ex) {
            if (ex.getReason() != Reason.TEMPORARY) {
                throw ex;
            }
            cleaningFailed(job, ex.getMessage());
        } catch (RuntimeException ex) {
            cleaningFailed(job, "DB 등 내부 오류: " + ex.getClass().getName());
        }
    }

    private void cleaningFailed(UploadJob job, String message) {
        log.warn("로컬 정리를 {}분 뒤에 다시 한다: recordingId={}, {}", CLEAN_WAIT.toMinutes(), job.recordingId(), message);
        postponeCleaning(job);
    }

    /** 객체가 있는지 한 번 더 본 뒤에 지운다. 이미 없는 파일은 지운 것으로, 바뀐 파일은 남길 것으로 보고 끝낸다. */
    private void deleteLocal(UploadJob job, StoredObject object) throws UploadException {
        if (!storage.find(job.objectKey()).equals(Optional.of(object))) {
            storage.checkAccess(); // 버킷이 없어도 객체가 없다고 답한다. 설정 오류면 전체를 멈춘다
            if (reportedMissing.add(job.recordingId())) {
                log.error("공개한 객체가 없거나 다르다. 로컬 파일을 지우지 않는다: recordingId={}", job.recordingId());
            }
            postponeCleaning(job);
            return;
        }
        boolean done = delete(job, job.relativePath(), job.sizeBytes(), job.fileModifiedAt());
        for (RecordingSegment segment : store.findCleanable(job)) {
            done &= delete(job, segment.getRelativePath(), segment.getSizeBytes(), segment.getModifiedAt());
        }
        if (done) {
            store.markCleaned(job);
            cleanAfter.remove(job.recordingId());
            reportedMissing.remove(job.recordingId());
        } else {
            postponeCleaning(job);
        }
    }

    private void postponeCleaning(UploadJob job) {
        cleanAfter.put(job.recordingId(), nanos.getAsLong() + CLEAN_WAIT.toNanos());
    }

    /** @return 더 할 일이 없으면 true */
    private boolean delete(UploadJob job, String relativePath, long sizeBytes, Instant modifiedAt) {
        DeleteResult result = files.delete(relativePath, sizeBytes, modifiedAt);
        if (result == DeleteResult.CHANGED) {
            log.warn("검증한 뒤에 바뀐 파일은 지우지 않고 남긴다: recordingId={}", job.recordingId());
        } else if (result == DeleteResult.FAILED) {
            log.warn("공개한 녹화의 로컬 파일을 지우지 못했다(다시 한다): recordingId={}", job.recordingId());
        }
        return result != DeleteResult.FAILED;
    }
}
