package com.yhs.livestreaming.recording.app;

import com.yhs.livestreaming.broadcast.app.api.BroadcastInfoQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.broadcast.app.api.StartedBroadcast;
import com.yhs.livestreaming.recording.app.ReconcileRepository.Reason;
import com.yhs.livestreaming.recording.domain.CloseEvidence;
import com.yhs.livestreaming.recording.domain.Recording;
import com.yhs.livestreaming.recording.domain.RecordingSegment;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * 방송·녹화 폴더·DB를 맞춰 본다(RC-W07). Hook과 이벤트가 모두 유실됐거나 Backend가 오래 멈췄어도 남은 파일로 녹화를 되살린다.
 *
 * <p>한 스레드에서만 부른다. 주기 검사가 맡은 녹화({@link Recording#isOpen})는 건드리지 않고, 녹화가 없는 방송은 만들지 않고 주기 검사에
 * 넘긴다. 상태는 {@link RecordingStore}로만 바꾸므로 검사·후처리·업로드 스레드와 겹쳐도 먼저 잠근 쪽의 결과를 다시 보고 반영한다.
 */
@Service
public class RecordingReconcileService {

    private static final Logger log = LoggerFactory.getLogger(RecordingReconcileService.class);

    private static final Duration FULL_INTERVAL = Duration.ofDays(1);
    /** 이전 회차가 읽은 뒤에 커밋된 방송을 찾으려고 겹쳐 읽는 범위(RC-D058 (1)). */
    private static final Duration OVERLAP = Duration.ofHours(1);
    /** 완료 Hook 없이 마감으로 볼 때 그대로여야 하는 시간(RC-D033 (1)). 회차 간격이 이보다 길다. */
    private static final Duration STABLE = Duration.ofSeconds(30);

    private record Look(long sizeBytes, Instant modifiedAt, long sinceNanos) {
    }

    private final BroadcastInfoQueryApi info;
    private final BroadcastQueryApi broadcasts;
    private final ReplayEligibility eligibility;
    private final RecordingFiles files;
    private final RecordingRepository recordings;
    private final RecordingStore store;
    private final RecordingInspectionService inspection;
    private final ReconcileRepository ledger;
    private final ExcessFiles excess;
    private final Clock clock;
    private final LongSupplier nanos;

    /** 여기까지의 방송은 정상으로 처리했다. 재시작하면 전체를 다시 읽으므로 저장하지 않는다. */
    private Instant position;
    private Long lastFull;
    /** 마감하지 않은 파일의 지난 회차 모습. */
    private Map<String, Look> looks = new HashMap<>();
    private Map<String, Long> unmatched = Map.of();
    private volatile boolean stopping;

    @Autowired
    public RecordingReconcileService(BroadcastInfoQueryApi info, BroadcastQueryApi broadcasts,
                                     ReplayEligibility eligibility, RecordingFiles files,
                                     RecordingRepository recordings, RecordingStore store,
                                     RecordingInspectionService inspection, ReconcileRepository ledger,
                                     ExcessFiles excess, Clock clock) {
        this(info, broadcasts, eligibility, files, recordings, store, inspection, ledger, excess, clock,
                System::nanoTime);
    }

    RecordingReconcileService(BroadcastInfoQueryApi info, BroadcastQueryApi broadcasts, ReplayEligibility eligibility,
                              RecordingFiles files, RecordingRepository recordings, RecordingStore store,
                              RecordingInspectionService inspection, ReconcileRepository ledger, ExcessFiles excess,
                              Clock clock, LongSupplier nanos) {
        this.info = info;
        this.broadcasts = broadcasts;
        this.eligibility = eligibility;
        this.files = files;
        this.recordings = recordings;
        this.store = store;
        this.inspection = inspection;
        this.ledger = ledger;
        this.excess = excess;
        this.clock = clock;
        this.nanos = nanos;
    }

    /** 한 회차. 한쪽이 실패해도 다른 쪽은 한다. */
    public void tick() {
        attempt("방송 대사", this::reconcileBroadcasts);
        attempt("녹화 폴더 대사", this::reconcileFolders);
    }

    /** 다음 방송이나 폴더부터 보지 않는다. */
    public void stop() {
        stopping = true;
    }

    private boolean attempt(String name, Runnable work) {
        if (stopping) {
            return false;
        }
        try {
            work.run();
            return true;
        } catch (RuntimeException ex) {
            log.warn("{} 실패(다음 회차에 다시 한다): type={}", name, ex.getClass().getName());
            return false;
        }
    }

    // ---- 녹화가 없는 방송(RC-D058) ----

    /** 상한을 고정해 끝까지 읽고, 모두 정상으로 처리했을 때만 위치를 옮긴다. */
    private void reconcileBroadcasts() {
        Instant until = clock.instant();
        long started = nanos.getAsLong();
        boolean full = lastFull == null || started - lastFull >= FULL_INTERVAL.toNanos();
        Instant after = full ? Instant.EPOCH : position.minus(OVERLAP);
        long afterId = 0;
        boolean handled = true;
        List<StartedBroadcast> page;
        do {
            page = info.findStartedBroadcasts(after, afterId, until, BroadcastInfoQueryApi.MAX_BATCH_SIZE);
            if (!page.isEmpty()) {
                Set<Long> recorded = recordings.findRecordedBroadcastIds(
                        page.stream().map(StartedBroadcast::broadcastId).toList());
                for (StartedBroadcast broadcast : page) {
                    if (stopping) {
                        return;
                    }
                    if (!recorded.contains(broadcast.broadcastId())) {
                        handled &= findRecordingOf(broadcast);
                    }
                }
                StartedBroadcast last = page.get(page.size() - 1);
                after = last.startedAt();
                afterId = last.broadcastId();
            }
        } while (page.size() == BroadcastInfoQueryApi.MAX_BATCH_SIZE);
        int resolved = ledger.resolveRecorded(clock.instant());
        if (resolved > 0) {
            log.info("녹화가 없던 방송의 녹화를 찾았다: count={}", resolved);
        }
        if (handled) {
            position = until;
            lastFull = full ? Long.valueOf(started) : lastFull;
        }
    }

    /** 끝나지 않은 방송은 주기 검사가 찾는다. @return 판단하지 못해 다시 봐야 하면 false */
    private boolean findRecordingOf(StartedBroadcast broadcast) {
        if (broadcast.endedAt() == null || eligibility.isExpired(broadcast.endedAt())) {
            return true;
        }
        FolderListing listing = files.list(broadcast.streamPathId());
        if (!listing.files().isEmpty()) {
            log.warn("끝난 방송의 녹화가 없고 파일은 있어 녹화를 만든다: broadcastId={}, files={}", broadcast.broadcastId(),
                    listing.files().size());
            inspection.watchEnded(broadcast.broadcastId(), broadcast.endedAt());
            return true;
        }
        ledger.recordMissing(broadcast.broadcastId(), listing.readable() ? Reason.NO_FILE : Reason.UNREADABLE,
                clock.instant());
        return listing.readable();
    }

    // ---- 녹화 폴더 ----

    private void reconcileFolders() {
        Optional<Set<String>> folders = files.listFolders();
        if (folders.isEmpty()) {
            log.warn("녹화 폴더 목록을 읽지 못했다(다음 회차에 다시 한다)");
            return;
        }
        Map<String, Look> before = looks;
        looks = new HashMap<>();
        Map<String, Long> found = new HashMap<>();
        for (String streamPathId : folders.get()) {
            if (stopping) {
                return;
            }
            attempt("녹화 폴더 확인", () -> {
                Optional<Recording> recording = recordings.findByStreamPathId(streamPathId);
                if (recording.isPresent()) {
                    check(recording.get(), before);
                } else if (broadcasts.findStatusByStreamPathId(streamPathId).isEmpty()) {
                    countUnmatched(streamPathId, found);
                }
            });
        }
        if (!found.isEmpty() && !found.equals(unmatched)) {
            log.warn("방송을 찾을 수 없는 녹화 폴더가 있다. 자동으로 지우지 않는다(recording_unmatched_folders): folders={}, bytes={}",
                    found.size(), found.values().stream().mapToLong(Long::longValue).sum());
        }
        unmatched = found;
    }

    /** DB를 잘못 연결하면 모든 폴더가 이렇게 보인다. 그래서 세기만 한다(RC-D063 (3)). */
    private void countUnmatched(String streamPathId, Map<String, Long> found) {
        FolderListing listing = files.list(streamPathId);
        if (!listing.readable()) {
            log.warn("방송을 찾을 수 없는 녹화 폴더를 읽지 못해 세지 못했다: streamPathId={}", streamPathId);
            return;
        }
        List<ObservedFile> listed = listing.files();
        if (!listed.isEmpty()) {
            long bytes = listed.stream().mapToLong(ObservedFile::sizeBytes).sum();
            ledger.recordUnmatched(streamPathId, listed.size(), bytes, clock.instant());
            found.put(streamPathId, bytes);
        }
    }

    /**
     * 수집을 끝낸 녹화의 폴더. 병합할 파일이 새로 나타났거나 바뀌었으면 수집을 다시 열어 주기 검사에 넘기고, 결과를 바꾸지 않는 파일(초과, 공개 뒤의
     * 파일, 증명할 수 없는 파일)은 여기서 마감한다. 그중 초과 파일만 지운다.
     */
    private void check(Recording recording, Map<String, Look> before) {
        if (recording.isOpen() || !eligibility.isPublishable(recording.getBroadcastId())) {
            return;
        }
        long id = recording.getId();
        Map<String, Instant> closings = recordings.findSegments(id).stream().filter(RecordingSegment::isClosed)
                .collect(Collectors.toMap(RecordingSegment::getRelativePath, RecordingSegment::getClosedAt));
        FolderListing listing = files.list(recording.getStreamPathId());
        if (!listing.readable()) {
            return;
        }
        if (recording.isWaitingForSources()) {
            store.reopenReturned(id, listing);
            return;
        }
        store.addFiles(id, listing.files().stream().map(ObservedFile::file).toList());
        Map<String, ObservedFile> present = listing.files().stream()
                .collect(Collectors.toMap(observed -> observed.file().relativePath(), Function.identity()));
        for (RecordingSegment segment : recordings.findSegments(id)) {
            ObservedFile file = present.get(segment.getRelativePath());
            if (file != null && segment.isClosed()) {
                store.reopenIfChanged(id, segment.getRelativePath(),
                        FileLookup.found(file.sizeBytes(), file.modifiedAt()), closings.get(segment.getRelativePath()));
            }
        }
        Recording now = recordings.findById(id).orElseThrow();
        if (now.isOpen()) {
            return; // 이제 주기 검사가 맡는다
        }
        for (RecordingSegment segment : recordings.findSegments(id)) {
            ObservedFile file = present.get(segment.getRelativePath());
            if (file != null && !segment.isClosed() && isStable(file, before)) {
                store.close(id, segment.getRelativePath(), CloseEvidence.INDIRECT, null,
                        FileLookup.found(file.sizeBytes(), file.modifiedAt()));
            }
        }
        if (!excess.delete(now)) {
            log.warn("초과 녹화 파일을 지우지 못했다(다음 회차에 다시 한다): broadcastId={}", now.getBroadcastId());
        }
    }

    private boolean isStable(ObservedFile file, Map<String, Look> before) {
        Look last = before.get(file.file().relativePath());
        boolean same = last != null && last.sizeBytes() == file.sizeBytes()
                && last.modifiedAt().equals(file.modifiedAt());
        Look look = new Look(file.sizeBytes(), file.modifiedAt(), same ? last.sinceNanos() : nanos.getAsLong());
        looks.put(file.file().relativePath(), look);
        return nanos.getAsLong() - look.sinceNanos() >= STABLE.toNanos();
    }
}
