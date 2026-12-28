package com.yhs.livestreaming.recording.app;

import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import com.yhs.livestreaming.recording.app.MediaPath.VideoCodec;
import com.yhs.livestreaming.recording.app.RecordingStore.Usage;
import com.yhs.livestreaming.recording.domain.BoundaryState;
import com.yhs.livestreaming.recording.domain.CloseEvidence;
import com.yhs.livestreaming.recording.domain.Inclusion;
import com.yhs.livestreaming.recording.domain.Recording;
import com.yhs.livestreaming.recording.domain.RecordingFile;
import com.yhs.livestreaming.recording.domain.RecordingSegment;
import com.yhs.livestreaming.recording.domain.StopReason;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.ToLongFunction;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * 진행 중인 녹화를 검사해 한도·디스크·코덱에 따라 멈추고, 파일 마감과 초과 파일 정리, 중지 설정 제거까지 이끈다(RC-D025,
 * RC-D030~RC-D035). 판단은 DB와 파일, MediaMTX의 현재 상태로 다시 하므로 재시작하거나 한 회차가 실패해도 다음 회차가 이어간다. 미지원 코덱이 쓰는
 * 파일의 확인({@link CodecWatch})만 메모리에 있어, 도중에 재시작하면 경계가 미확정으로 남는다.
 *
 * <p>한 회차의 순서: 디스크 → 모든 녹화의 중지 의도 저장(외부 호출 없음) → 방송별 Control API 호출과 마감·정리. Control API는 호출마다 Timeout이
 * 있고, 한 회차에 쓰는 시간({@link #CONTROL_BUDGET})과 연속 통신 실패 횟수로 더 줄인다. 방송 하나의 예외는 그 방송에서 끝난다.
 *
 * <p>한 스레드에서만 부른다({@link #watch}는 어느 스레드에서나 부를 수 있다).
 */
@Service
public class RecordingInspectionService {

    private static final Logger log = LoggerFactory.getLogger(RecordingInspectionService.class);

    /** 완료 Hook 없이 마감으로 볼 때 크기와 수정 시각이 그대로여야 하는 시간(RC-D033 (1)). */
    private static final Duration STABLE = Duration.ofSeconds(30);
    /** 한 회차에서 Control API 호출을 새로 시작할 수 있는 시간. 넘으면 남은 방송은 다음 회차에 먼저 본다. */
    private static final Duration CONTROL_BUDGET = Duration.ofSeconds(10);
    private static final int MAX_CONSECUTIVE_OUTAGES = 3;

    private record Observation(long sizeBytes, Instant modifiedAt, long sinceNanos) {
    }

    /** 파일이 늦게 보일 수 있어, 파일이 없는 미지원 코덱은 같은 연결이 이만큼 이어진 뒤에 확정한다. */
    private static final Duration NO_FILE_WAIT = Duration.ofSeconds(20);

    private record Verified(MediaPath connection, Set<String> files) {
    }

    private record Sighting(MediaPath connection, long sinceNanos) {
    }

    private final BroadcastQueryApi broadcasts;
    private final RecordingFiles files;
    private final RecordingMediaControl media;
    private final RecordingDiskMonitor disk;
    private final RecordingRepository recordings;
    private final RecordingStore store;
    private final RecordingIngestService ingest;
    private final MediaClock mediaClock;
    private final RecordingProperties properties;
    private final Clock clock;
    private final LongSupplier nanos;
    private final RecordingFailureLog failures;

    /** 시작 이벤트를 받았지만 아직 녹화가 없는 방송. 재시작 뒤의 누락은 RC-BE-06 대사가 맡는다. */
    private final Set<Long> watched = ConcurrentHashMap.newKeySet();
    /** 쓰는 중인 파일의 마지막 모습. 상대 경로 → 관찰. */
    private Map<String, Observation> observations = new HashMap<>();
    /** H264임을 확인한 연결과 그때까지 등록된 파일. 재연결하면 다시 확인한다(RC-D032 (1)). */
    private final Map<Long, Verified> verified = new HashMap<>();
    /** 미지원 코덱으로 멈추기로 했고, 그 연결이 쓰는 파일을 확인하는 중인 녹화. */
    private final Map<Long, CodecWatch> codecWatches = new HashMap<>();
    /** 경계 미확정을 이 프로세스가 처음 본 때(단조 시계). 재시작하면 다시 기다린다. */
    private final Map<Long, Long> undeterminedSince = new HashMap<>();
    /** 파일 없이 미지원 코덱으로 보이는 방송의 연결과 처음 본 때. */
    private final Map<Long, Sighting> unsupportedWithoutFile = new HashMap<>();
    /** 방송별로 마지막에 Control API로 확인한 회차. 오래된 방송부터 본다. */
    private final Map<Long, Long> lastControlled = new HashMap<>();
    private long round;

    @Autowired
    public RecordingInspectionService(BroadcastQueryApi broadcasts, RecordingFiles files, RecordingMediaControl media,
                                      RecordingDiskMonitor disk, RecordingRepository recordings, RecordingStore store,
                                      RecordingIngestService ingest, MediaClock mediaClock,
                                      RecordingProperties properties, Clock clock) {
        this(broadcasts, files, media, disk, recordings, store, ingest, mediaClock, properties, clock,
                System::nanoTime);
    }

    RecordingInspectionService(BroadcastQueryApi broadcasts, RecordingFiles files, RecordingMediaControl media,
                               RecordingDiskMonitor disk, RecordingRepository recordings, RecordingStore store,
                               RecordingIngestService ingest, MediaClock mediaClock,
                               RecordingProperties properties, Clock clock, LongSupplier nanos) {
        this.broadcasts = broadcasts;
        this.files = files;
        this.media = media;
        this.disk = disk;
        this.recordings = recordings;
        this.store = store;
        this.ingest = ingest;
        this.mediaClock = mediaClock;
        this.properties = properties;
        this.clock = clock;
        this.nanos = nanos;
        this.failures = new RecordingFailureLog(log, nanos);
    }

    /** 방송이 시작·재개됐다. 녹화 Hook이 유실돼도 다음 회차가 파일과 코덱을 확인한다. */
    public void watch(long broadcastId) {
        watched.add(broadcastId);
    }

    /** 10초 주기 검사: 디스크를 재고 모든 녹화를 본다. */
    public void tick() {
        disk.check();
        inspect();
    }

    /** 이벤트로 앞당긴 검사. 디스크 조회 횟수가 판정에 쓰이므로 여기서는 재지 않는다. */
    public void inspect() {
        round++;
        MediaCalls calls = new MediaCalls();
        long started = mediaClock.now();
        List<Recording> open = recordings.findOpen();
        Map<String, Observation> before = observations;
        observations = new HashMap<>();
        forEach(open, Recording::getBroadcastId, recording -> enforce(recording, before));

        // 신규 제한 중이면 Control API를 부르므로 중지 의도를 모두 저장한 뒤에 한다
        forEach(List.copyOf(watched), Long::longValue, id -> findMissedFiles(id, calls));
        forEach(List.copyOf(watched), Long::longValue, id -> checkWithoutFile(id, calls));
        List<Recording> targets = recordings.findOpen();
        Set<Long> ids = targets.stream().map(Recording::getId).collect(Collectors.toSet());
        verified.keySet().retainAll(ids);
        codecWatches.keySet().retainAll(ids);
        undeterminedSince.keySet().retainAll(ids);
        unsupportedWithoutFile.keySet().retainAll(watched);
        lastControlled.keySet().retainAll(ids);
        forEach(targets.stream().sorted(Comparator.comparing(RecordingInspectionService::isStopPending).reversed()
                        .thenComparing(recording -> lastControlled.getOrDefault(recording.getId(), 0L))).toList(),
                Recording::getBroadcastId, recording -> control(recording, calls));
        if (!mediaClock.hasSampleSince(started)) {
            calls.sampleClock(); // 녹화가 없을 때도 시계 차이를 이어서 재야 신규 제한이 시작될 때 쓸 수 있다
        }
    }

    private static boolean isStopPending(Recording recording) {
        return recording.isStopRequested() && recording.getStopAppliedAt() == null;
    }

    private <T> void forEach(List<T> targets, ToLongFunction<T> broadcastId, Consumer<T> work) {
        for (T target : targets) {
            try {
                work.accept(target);
            } catch (RuntimeException ex) {
                failures.warn("녹화 검사 실패(다음 회차에 다시 본다) " + ex.getClass().getName(),
                        broadcastId.applyAsLong(target));
            }
        }
    }

    // ---- 녹화가 아직 없는 방송 ----

    private void findMissedFiles(long broadcastId, MediaCalls calls) {
        Optional<BroadcastStatusView> broadcast = broadcasts.findStatus(broadcastId);
        if (recordings.findByBroadcastId(broadcastId).isPresent()) {
            watched.remove(broadcastId);
            return;
        }
        if (broadcast.isPresent()) {
            FolderListing listing = files.list(broadcast.get().streamPathId());
            if (!listing.files().isEmpty()) {
                ingest.registerNew(broadcast.get(), true, listing.files().stream().map(ObservedFile::file).toList(),
                        calls::sampleClock);
                watched.remove(broadcastId);
                return;
            }
            if (!listing.readable()) {
                return; // 끝난 방송이어도 남은 파일이 있을 수 있다. 폴더를 읽을 때까지 다시 본다
            }
        }
        if (isOver(broadcast)) {
            watched.remove(broadcastId);
        }
    }

    /** 파일이 없는 방송은 녹화를 만들지 않는다. 녹화할 수 없다는 것이 확인됐을 때만 이유를 남긴다. */
    private void checkWithoutFile(long broadcastId, MediaCalls calls) {
        Optional<BroadcastStatusView> found = broadcasts.findStatus(broadcastId);
        if (found.isEmpty()) {
            return;
        }
        BroadcastStatusView broadcast = found.get();
        MediaPath path = calls.findPath(broadcast.streamPathId());
        if (path.state() != MediaPath.State.PUBLISHING) {
            return;
        }
        FolderListing listing = files.list(broadcast.streamPathId());
        if (!listing.readable()) {
            // 앞선 파일이 있는지 모른다. 녹화 불가로 확정하지 않고, 디스크 제한 중이면 송출 시작 시각으로 신규인지 가려 멈추기만 한다
            if (disk.verdict().admissionBlock() != null) {
                store.register(broadcast, ingest.admissionOfUnreadFolder(path.availableAt(), calls::sampleClock),
                        List.of());
                watched.remove(broadcastId);
            }
        } else if (listing.files().isEmpty() && path.codec() == VideoCodec.UNSUPPORTED
                && isStillUnsupported(broadcast.streamPathId(), path, calls)) {
            Sighting first = unsupportedWithoutFile.get(broadcastId);
            if (first == null || !first.connection().isSameConnection(path)) {
                unsupportedWithoutFile.put(broadcastId, new Sighting(path, nanos.getAsLong()));
            } else if (nanos.getAsLong() - first.sinceNanos() >= NO_FILE_WAIT.toNanos()) {
                store.registerUnsupported(broadcast);
                watched.remove(broadcastId);
            }
        }
    }

    // ---- 1단계: 외부 호출 없이 중지 의도를 정한다 ----

    private void enforce(Recording recording, Map<String, Observation> before) {
        List<RecordingSegment> segments = recordings.findSegments(recording.getId());
        if (observe(segments, before)) {
            // 쓰는 중인 파일이 없거나 멈췄다. 분할·재연결로 생긴 파일의 Hook을 놓쳤을 수 있어 이 방송의 폴더만 본다
            store.addFiles(recording.getId(), files.list(recording.getStreamPathId()).files().stream()
                    .map(ObservedFile::file).toList());
            segments = recordings.findSegments(recording.getId());
            observe(segments, before);
        }
        if (recording.isStopRequested()) {
            if (recording.getBoundaryState() == BoundaryState.UNDETERMINED && isLateFileWaitOver(recording.getId())) {
                store.resolveBoundary(recording.getId(), files.list(recording.getStreamPathId()));
            }
            return;
        }
        Usage usage = usageOf(segments);
        StopReason reason = usage.durationMs() >= properties.maxDuration().toMillis() ? StopReason.DURATION_LIMIT
                : usage.bytes() >= properties.maxBytes() ? StopReason.SIZE_LIMIT : disk.verdict().runningStop();
        if (reason != null) {
            store.requestStop(recording.getId(), reason, files.list(recording.getStreamPathId()), usage);
            undeterminedSince.put(recording.getId(), nanos.getAsLong());
        }
    }

    private boolean isLateFileWaitOver(long recordingId) {
        long now = nanos.getAsLong();
        Long since = undeterminedSince.putIfAbsent(recordingId, now);
        return since != null && now - since >= RecordingDiskMonitor.LATE_FILE_WAIT.toNanos();
    }

    /** 쓰는 중인 파일의 크기와 수정 시각을 본다. 자라는 파일이 하나도 없으면 true다. */
    private boolean observe(List<RecordingSegment> segments, Map<String, Observation> before) {
        boolean growing = false;
        for (RecordingSegment segment : segments) {
            if (segment.isClosed()) {
                continue;
            }
            String path = segment.getRelativePath();
            Observation last = before.get(path);
            FileLookup now = files.find(path);
            if (!now.isFound()) {
                if (last != null) {
                    // 누적값은 마지막으로 본 크기를 쓰되, 확인하지 못한 시간은 안정된 시간으로 세지 않는다
                    observations.put(path, new Observation(last.sizeBytes(), last.modifiedAt(), nanos.getAsLong()));
                }
                continue;
            }
            boolean same = last != null && last.sizeBytes() == now.sizeBytes()
                    && last.modifiedAt().equals(now.modifiedAt());
            growing |= last != null && !same;
            observations.put(path, new Observation(now.sizeBytes(), now.modifiedAt(),
                    same ? last.sinceNanos() : nanos.getAsLong()));
        }
        return !growing;
    }

    /** 누적 녹화 시간과 원본 크기(RC-D031 (3)). 마감된 구간은 저장한 값을, 쓰는 중인 파일은 방금 본 값을 한 번씩만 더한다. */
    private Usage usageOf(List<RecordingSegment> segments) {
        long duration = 0;
        long bytes = 0;
        for (RecordingSegment segment : segments) {
            Observation open = observations.get(segment.getRelativePath());
            Long length = segment.isClosed() || open == null ? segment.getDurationMs()
                    : RecordingSegment.estimateMillis(segment.getStartedAt(), open.modifiedAt());
            duration += length == null ? 0 : length;
            bytes += segment.isClosed() ? segment.getSizeBytes() : open == null ? 0 : open.sizeBytes();
        }
        return new Usage(duration, bytes);
    }

    // ---- 2단계: MediaMTX 확인, 중지 적용, 마감과 정리 ----

    private void control(Recording target, MediaCalls calls) {
        long id = target.getId();
        MediaPath path = calls.findPath(target.getStreamPathId());
        if (!calls.wasSkipped()) {
            lastControlled.put(id, round);
        }
        if (!target.isStopRequested()) {
            checkCodec(target, path, calls);
        }
        boolean watching = watchCodec(target, path, calls);
        Recording recording = reload(target);
        // 송출 조회보다 나중에 읽어야 한다. 먼저 읽으면 그 사이 끝난 방송의 옛 상태로 판단한다
        boolean over = isOver(broadcasts.findStatus(recording.getBroadcastId()));
        boolean stopConfirmed = false;
        if (!watching && recording.isStopRequested() && recording.getStopConfigRemovedAt() == null
                && (!over || path.state() == MediaPath.State.PUBLISHING)) {
            stopConfirmed = applyStop(recording, calls);
        }
        closeSilentFiles(recording, path.state() == MediaPath.State.IDLE || stopConfirmed);
        deleteExcess(recording);
        if (over && path.state() == MediaPath.State.IDLE) {
            finish(recording, calls);
        }
    }

    /** 연결마다 코덱을 한 번 확인한다(RC-D032). 미지원이면 의도를 저장하고 그 연결이 쓰는 파일을 지켜보기 시작한다. */
    private void checkCodec(Recording recording, MediaPath path, MediaCalls calls) {
        if (path.state() != MediaPath.State.PUBLISHING) {
            return;
        }
        long id = recording.getId();
        Verified confirmed = verified.get(id);
        boolean known = confirmed != null && confirmed.connection().isSameConnection(path);
        if (known || path.codec() == VideoCodec.H264) {
            verified.put(id, new Verified(path, recordings.findSegments(id).stream()
                    .map(RecordingSegment::getRelativePath).collect(Collectors.toSet())));
        } else if (path.codec() == VideoCodec.UNSUPPORTED) {
            FolderListing listing = files.list(recording.getStreamPathId());
            if (!isStillUnsupported(recording.getStreamPathId(), path, calls)) {
                return;
            }
            store.requestStop(id, StopReason.UNSUPPORTED_CODEC, listing, usageOf(recordings.findSegments(id)));
            CodecWatch watch = new CodecWatch(path, confirmed == null ? Set.of() : confirmed.files());
            watch.look(listing, nanos.getAsLong());
            codecWatches.put(id, watch);
        }
    }

    /**
     * 미지원 코덱 연결이 쓰는 파일을 확인해 경계를 정한다(RC-D035 (9)). 녹화를 멈추면 파일이 더 커지지 않으므로 확인하는 동안(보통 20초,
     * 검사가 밀리지 않으면 최대 약 30초)만 중지 적용을 미룬다. 연결이 바뀌거나 디스크가 위험하면 확인을 그만두고 미확정으로 멈춘다.
     *
     * @return 아직 확인하는 중이면 true
     */
    private boolean watchCodec(Recording recording, MediaPath path, MediaCalls calls) {
        long id = recording.getId();
        CodecWatch watch = codecWatches.get(id);
        if (watch == null) {
            return false;
        }
        boolean unanswered = isUnanswered(path);
        if (disk.verdict().runningStop() != null || !unanswered && !watch.connection().isSameConnection(path)) {
            codecWatches.remove(id);
            return false;
        }
        if (!watch.isDue(nanos.getAsLong())) {
            return true;
        }
        FolderListing listing = unanswered ? FolderListing.unreadable() : files.list(recording.getStreamPathId());
        if (!unanswered) {
            MediaPath again = calls.findPath(recording.getStreamPathId());
            if (isUnanswered(again)) {
                listing = FolderListing.unreadable(); // 읽는 동안 같은 연결이었는지 모른다
            } else if (!again.isSameConnection(path)) {
                codecWatches.remove(id);
                return false;
            }
        }
        watch.look(listing, nanos.getAsLong());
        if (!watch.isFinished()) {
            return true;
        }
        codecWatches.remove(id);
        if (watch.isConclusive()) {
            store.resolveCodecBoundary(id, listing, watch.writer(),
                    RecordingFile.orderOf(path.availableAt()));
        }
        return false;
    }

    private static boolean isUnanswered(MediaPath path) {
        return path.state() == MediaPath.State.UNAVAILABLE || path.state() == MediaPath.State.UNKNOWN;
    }

    /** 판정하는 사이 다른 연결로 바뀌지 않았는지 다시 본다(RC-D032 (4)). */
    private static boolean isStillUnsupported(String streamPathId, MediaPath path, MediaCalls calls) {
        MediaPath again = calls.findPath(streamPathId);
        return again.isSameConnection(path) && again.codec() == VideoCodec.UNSUPPORTED;
    }

    /** 매 회차 확인한다. MediaMTX가 재시작하면 설정이 사라지기 때문이다(RC-D025 (3)). */
    private boolean applyStop(Recording recording, MediaCalls calls) {
        ControlResult result = calls.ensureStopped(recording.getStreamPathId());
        if (result != ControlResult.DONE) {
            failures.warn("녹화 중지 적용 실패(다음 회차에 다시 요청한다) " + result, recording.getBroadcastId());
            return false;
        }
        if (recording.getStopAppliedAt() == null) {
            store.markStopApplied(recording.getId());
        }
        return true;
    }

    /** 완료 Hook이 없는 파일을 간접 증거로 마감한다(RC-D033 (1)). */
    private void closeSilentFiles(Recording recording, boolean writerStopped) {
        List<RecordingSegment> segments = recordings.findSegments(recording.getId());
        for (int i = 0; i < segments.size(); i++) {
            RecordingSegment segment = segments.get(i);
            Observation seen = observations.get(segment.getRelativePath());
            boolean evidence = writerStopped || i < segments.size() - 1;
            if (segment.isClosed() || !evidence || seen == null
                    || nanos.getAsLong() - seen.sinceNanos() < STABLE.toNanos()) {
                continue;
            }
            FileLookup now = files.find(segment.getRelativePath());
            if (now.isFound() && now.sizeBytes() == seen.sizeBytes() && now.modifiedAt().equals(seen.modifiedAt())) {
                store.close(recording.getId(), segment.getRelativePath(), CloseEvidence.INDIRECT, null, now);
            }
        }
    }

    private void deleteExcess(Recording recording) {
        for (RecordingSegment segment : recordings.findSegments(recording.getId())) {
            if (!isUndeletedExcess(recording, segment) || !segment.isClosed()) {
                continue;
            }
            Instant observedAt = clock.instant();
            switch (files.delete(segment.getRelativePath(), segment.getSizeBytes(), segment.getModifiedAt())) {
                case DELETED, MISSING -> store.markExcessDeleted(recording.getId(), segment.getRelativePath());
                case CHANGED -> {
                    FileLookup now = files.find(segment.getRelativePath());
                    if (now.isFound()) {
                        store.reopenIfChanged(recording.getId(), segment.getRelativePath(), now, observedAt);
                    }
                }
                case FAILED -> failures.warn("초과 녹화 파일을 지우지 못했다", recording.getBroadcastId());
            }
        }
    }

    private void finish(Recording target, MediaCalls calls) {
        long id = target.getId();
        if (target.getIngestFinishedAt() == null) {
            Instant observedAt = clock.instant();
            if (!store.finishIngest(id, files.list(target.getStreamPathId()), observedAt)) {
                failures.warn("등록한 녹화 파일이 폴더에 없어 수집을 끝낼 수 없다", target.getBroadcastId());
            }
        }
        Recording recording = reload(target);
        if (recording.getIngestFinishedAt() == null || !recording.isStopRequested()
                || recording.getStopConfigRemovedAt() != null
                || recordings.findSegments(id).stream().anyMatch(segment -> isUndeletedExcess(recording, segment))) {
            return;
        }
        ControlResult result = calls.removeStop(recording.getStreamPathId());
        if (result == ControlResult.DONE) {
            store.markStopConfigRemoved(id);
        } else {
            failures.warn("녹화 중지 설정 제거 실패(다음 회차에 다시 요청한다) " + result, recording.getBroadcastId());
        }
    }

    private static boolean isUndeletedExcess(Recording recording, RecordingSegment segment) {
        return recording.inclusionOf(segment.getStartOrder()) == Inclusion.EXCESS && segment.getExcessDeletedAt() == null;
    }

    private Recording reload(Recording recording) {
        return recordings.findByBroadcastId(recording.getBroadcastId()).orElseThrow();
    }

    /** 끝났거나 삭제된 방송인지. */
    private static boolean isOver(Optional<BroadcastStatusView> broadcast) {
        return broadcast.isEmpty() || broadcast.get().status() == BroadcastState.ENDED;
    }

    /** 한 회차의 Control API 호출. 시간 예산을 다 쓰거나 통신이 연달아 실패하면 부르지 않고 "모름"으로 답한다. */
    private final class MediaCalls {

        private final long startedNanos = nanos.getAsLong();
        private int outages;
        private boolean skipped;

        MediaPath findPath(String streamPathId) {
            return call(() -> media.findPath(streamPathId), path -> path.state() == MediaPath.State.UNAVAILABLE,
                    MediaPath.of(MediaPath.State.UNAVAILABLE));
        }

        void sampleClock() {
            call(media::sampleClock, answered -> !answered, false);
        }

        ControlResult ensureStopped(String streamPathId) {
            return call(() -> media.ensureStopped(streamPathId), result -> result == ControlResult.UNAVAILABLE,
                    ControlResult.UNAVAILABLE);
        }

        ControlResult removeStop(String streamPathId) {
            return call(() -> media.removeStop(streamPathId), result -> result == ControlResult.UNAVAILABLE,
                    ControlResult.UNAVAILABLE);
        }

        /** 마지막 호출이 실제로는 나가지 않았는지. */
        boolean wasSkipped() {
            return skipped;
        }

        private <T> T call(Supplier<T> request, Predicate<T> isOutage, T fallback) {
            skipped = outages >= MAX_CONSECUTIVE_OUTAGES
                    || nanos.getAsLong() - startedNanos >= CONTROL_BUDGET.toNanos();
            if (skipped) {
                return fallback;
            }
            T result = request.get();
            outages = isOutage.test(result) ? outages + 1 : 0;
            return result;
        }
    }
}
