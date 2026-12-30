package com.yhs.livestreaming.recording.app;

import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import com.yhs.livestreaming.broadcast.app.api.LiveBroadcast;
import com.yhs.livestreaming.recording.app.MediaPath.VideoCodec;
import com.yhs.livestreaming.recording.app.RecordingStore.Usage;
import com.yhs.livestreaming.recording.domain.BoundaryState;
import com.yhs.livestreaming.recording.domain.CloseEvidence;
import com.yhs.livestreaming.recording.domain.Recording;
import com.yhs.livestreaming.recording.domain.RecordingFile;
import com.yhs.livestreaming.recording.domain.RecordingSegment;
import com.yhs.livestreaming.recording.domain.StopReason;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.ToLongFunction;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * 진행 중인 녹화를 검사해 한도·디스크·코덱에 따라 멈추고, 파일 마감과 초과 파일 정리, 중지 설정 제거까지 이끈다(RC-D025,
 * RC-D030~RC-D038). 판단은 DB와 파일, MediaMTX의 현재 상태로 다시 하므로 재시작하거나 한 회차가 실패해도 다음 회차가 이어간다. 미지원 코덱이 쓰는
 * 파일의 확인({@link CodecWatch})만 메모리에 있어, 도중에 재시작하면 경계가 미확정으로 남는다.
 *
 * <p>한 회차의 순서: 디스크 → 모든 녹화의 중지 의도 저장(외부 호출 없음) → 적용하지 못한 중지 → LIVE인데 녹화가 없는 방송 찾기(주기 검사만)와
 * 탐색 → 새로 생겼거나 실패한 중지 → 나머지 녹화. Control API를 부르는 일은 시간과 연속 통신 실패 횟수를 따로 제한하고({@link MediaCalls}), 각각 오래 못 본 방송부터 본다. 그래서 한쪽이 느리거나
 * 계속 실패해도 다른 쪽의 차례가 온다. 방송 하나의 예외는 그 방송에서 끝난다.
 *
 * <p>한 스레드에서만 부른다({@link #watch}는 어느 스레드에서나 부를 수 있다). 중지 요청만 여러 스레드가 함께 보내고(RC-D037), 그
 * 스레드는 HTTP 요청만 한다. 상태와 DB는 요청이 모두 끝난 뒤 검사 스레드가 바꾼다.
 */
@Service
public class RecordingInspectionService {

    private static final Logger log = LoggerFactory.getLogger(RecordingInspectionService.class);

    /** 완료 Hook 없이 마감으로 볼 때 크기와 수정 시각이 그대로여야 하는 시간(RC-D033 (1)). */
    private static final Duration STABLE = Duration.ofSeconds(30);
    /** 이전 파일의 마지막 쓰기가 끝나기에 넉넉한 시간. 이보다 뒤에 커진 파일만 지금 쓰는 파일로 본다. */
    private static final Duration LAST_WRITE = Duration.ofSeconds(5);
    /** 나머지 녹화를 보기 시작할 때까지 쓴 시간을 뺀 만큼만 새 호출을 시작한다. 남은 방송은 다음 회차에 먼저 본다. */
    private static final Duration CONTROL_BUDGET = Duration.ofSeconds(10);
    /** 중지를 한 번 모아 보낼 때와 탐색이 새 호출을 시작할 수 있는 시간. 중지는 한 회차에 여러 번 모아 보낼 수 있다. */
    private static final Duration STOP_BUDGET = Duration.ofSeconds(5);
    private static final Duration SEARCH_BUDGET = Duration.ofSeconds(2);
    /** 앞에서 시간을 다 썼어도 나머지 녹화를 위해 남기는 시간. */
    private static final Duration MIN_BUDGET = Duration.ofSeconds(3);
    private static final int MAX_CONSECUTIVE_OUTAGES = 3;
    /** 함께 보내는 중지 요청 수. 모든 응답이 1초여도 방송 50개의 요청을 STOP_BUDGET 안에 시작한다(RC-D037). */
    private static final int STOP_CONCURRENCY = 16;
    /** 한 회차에 읽는 LIVE 방송 수. 더 있으면 다음 회차에 이어서 읽는다. */
    private static final int LIVE_PAGE = 100;

    /**
     * @param sinceNanos      이 크기와 수정 시각을 처음 본 때
     * @param seenNanos       마지막으로 본 때
     * @param grewAfterNanos  마지막으로 커지기 직전에 본 때. 커지는 것을 본 적이 없으면 null
     */
    private record Observation(long sizeBytes, Instant modifiedAt, long sinceNanos, long seenNanos,
                               Long grewAfterNanos) {
    }

    /** 파일이 늦게 보일 수 있어, 파일이 없는 미지원 코덱은 같은 연결이 이만큼 이어진 뒤에 확정한다. */
    private static final Duration NO_FILE_WAIT = Duration.ofSeconds(20);

    /** 한도에 닿았는데 다음 파일이 아직 없을 때 중지를 미루는 시간. 지난 뒤의 첫 확인에서 멈춘다. */
    private static final Duration NEXT_FILE_WAIT = Duration.ofSeconds(5);
    /** 닫힌 파일이 이 안에 쓰는 중이었을 때만 미룬다. 주기 10초에 짧은 회차 하나를 더한 값이다. */
    private static final Duration SPLIT_SEEN_WITHIN = Duration.ofSeconds(12);

    /** 원본이 없는 시간을 세는 간격의 상한이자 저장하는 단위. */
    private static final Duration MISSING_STEP = Duration.ofMinutes(1);

    /** @param confirmedNanos 아직 저장하지 않은 확인 시간 */
    private record MissingCount(long seenNanos, long confirmedNanos) {
    }

    private record Verified(MediaPath connection, Set<String> files) {
    }

    private record Sighting(MediaPath connection, long sinceNanos) {
    }

    private final BroadcastQueryApi broadcasts;
    private final RecordingFiles files;
    private final RecordingMediaControl media;
    private final RecordingDiskMonitor disk;
    private final RecordingCapacityMonitor capacity;
    private final RecordingRepository recordings;
    private final RecordingStore store;
    private final ExcessFiles excess;
    private final RecordingIngestService ingest;
    private final MediaClock mediaClock;
    private final RecordingProperties properties;
    private final Clock clock;
    private final LongSupplier nanos;
    private final RecordingFailureLog failures;
    private final ParallelCalls.Runner parallel;

    /** 시작 이벤트를 받았거나 LIVE인데 아직 녹화가 없는 방송. 끝난 방송의 누락은 대사({@code RecordingReconcileService})가 찾아 여기에 더한다. */
    private final Set<Long> watched = ConcurrentHashMap.newKeySet();
    /** 대사가 찾은 방송이 끝난 때(단조 시계). 녹화가 생기면 지운다. */
    private final Map<Long, Long> endedNanos = new ConcurrentHashMap<>();
    /** 쓰는 중인 파일의 마지막 모습. 상대 경로 → 관찰. */
    private Map<String, Observation> observations = new HashMap<>();
    /** H264임을 확인한 연결과 그때까지 등록된 파일. 재연결하면 다시 확인한다(RC-D032 (1)). */
    private final Map<Long, Verified> verified = new HashMap<>();
    /** 미지원 코덱으로 멈추기로 했고, 그 연결이 쓰는 파일을 확인하는 중인 녹화. */
    private final Map<Long, CodecWatch> codecWatches = new HashMap<>();
    /** 중지를 저장한 뒤 녹화가 실제로 멈춘 것을 이 프로세스가 처음 확인한 때(단조 시계). 재시작하면 다시 확인하고 기다린다. */
    private final Map<Long, Long> writerStoppedSince = new HashMap<>();
    /** 등록한 파일이 폴더에 없는 녹화. */
    private final Map<Long, MissingCount> sourceMissing = new HashMap<>();
    /** 파일 없이 미지원 코덱으로 보이는 방송의 연결과 처음 본 때. */
    private final Map<Long, Sighting> unsupportedWithoutFile = new HashMap<>();
    /** 다음 파일을 기다리느라 한도 중지를 처음 미룬 때. 지우지 않아 한 녹화에서 한 번만 미룬다. */
    private final Map<Long, Long> limitDelayedSince = new HashMap<>();
    /** 방송별로 마지막에 Control API로 확인한 회차. 오래된 방송부터 본다. */
    private final Map<Long, Long> lastControlled = new HashMap<>();
    /** 녹화가 없는 방송별로 마지막에 Control API로 찾아본 회차. */
    private final Map<Long, Long> lastSearched = new HashMap<>();
    /** 적용하지 못한 중지별로 마지막에 요청을 보낸 회차. */
    private final Map<Long, Long> lastStopSent = new HashMap<>();
    /** 이번 회차에 중지 설정이 있음을 확인한 녹화. */
    private final Set<Long> stopConfirmed = new HashSet<>();
    /** LIVE 방송을 어디까지 읽었는지. */
    private long lastLive;
    private long round;

    @Autowired
    public RecordingInspectionService(BroadcastQueryApi broadcasts, RecordingFiles files, RecordingMediaControl media,
                                      RecordingDiskMonitor disk, RecordingCapacityMonitor capacity,
                                      RecordingRepository recordings, RecordingStore store,
                                      RecordingIngestService ingest, MediaClock mediaClock,
                                      RecordingProperties properties, Clock clock) {
        this(broadcasts, files, media, disk, capacity, recordings, store, ingest, mediaClock, properties, clock,
                System::nanoTime, new ParallelCalls("recording-stop-")::forEach);
    }

    RecordingInspectionService(BroadcastQueryApi broadcasts, RecordingFiles files, RecordingMediaControl media,
                               RecordingDiskMonitor disk, RecordingCapacityMonitor capacity,
                               RecordingRepository recordings, RecordingStore store,
                               RecordingIngestService ingest, MediaClock mediaClock,
                               RecordingProperties properties, Clock clock, LongSupplier nanos,
                               ParallelCalls.Runner parallel) {
        this.broadcasts = broadcasts;
        this.files = files;
        this.media = media;
        this.disk = disk;
        this.capacity = capacity;
        this.recordings = recordings;
        this.store = store;
        this.excess = new ExcessFiles(files, recordings, store);
        this.ingest = ingest;
        this.mediaClock = mediaClock;
        this.properties = properties;
        this.clock = clock;
        this.nanos = nanos;
        this.failures = new RecordingFailureLog(log, nanos);
        this.parallel = parallel;
    }

    /** 방송이 시작·재개됐다. 녹화 Hook이 유실돼도 다음 회차가 파일과 코덱을 확인한다. */
    public void watch(long broadcastId) {
        watched.add(broadcastId);
    }

    /**
     * 끝난 방송의 녹화를 찾게 한다(RC-D058 (3)). 신규 제한보다 먼저 끝난 방송의 파일은 모두 제한 전에 시작했으므로 기존 녹화다(RC-D026 (4)).
     */
    void watchEnded(long broadcastId, Instant endedAt) {
        endedNanos.put(broadcastId, nanos.getAsLong() - Duration.between(endedAt, clock.instant()).toNanos());
        watched.add(broadcastId);
    }

    /** 10초 주기 검사: 디스크와 다시보기 용량을 재고 모든 녹화를 본다. 놓친 LIVE 방송도 찾는다. */
    public void tick() {
        disk.check();
        capacity.check();
        inspect(true);
    }

    /** 이벤트로 앞당긴 검사. 디스크 조회 횟수가 판정에 쓰이므로 여기서는 재지 않는다. */
    public void inspect() {
        inspect(false);
    }

    private void inspect(boolean findLive) {
        round++;
        stopConfirmed.clear();
        long startedNanos = nanos.getAsLong();
        long started = mediaClock.now();
        List<Recording> open = recordings.findOpen();
        Map<String, Observation> before = observations;
        observations = new HashMap<>();
        forEach(open, Recording::getBroadcastId, recording -> enforce(recording, before));

        // Control API를 부르는 일은 중지 의도를 모두 저장한 뒤에 한다
        applyStops();

        if (findLive) {
            watchUnrecorded();
        }
        MediaCalls searchCalls = new MediaCalls(SEARCH_BUDGET);
        forEach(List.copyOf(watched), Long::longValue, id -> findMissedFiles(id, searchCalls));
        lastSearched.keySet().retainAll(watched);
        forEach(watched.stream().sorted(Comparator.comparing(id -> lastSearched.getOrDefault(id, 0L))).toList(),
                Long::longValue, id -> checkWithoutFile(id, searchCalls));

        applyStops(); // 방금 찾은 녹화의 중지와, 앞에서 보내지 못했거나 실패한 중지
        stopDelayed();
        List<Recording> targets = recordings.findOpen();
        Set<Long> ids = targets.stream().map(Recording::getId).collect(Collectors.toSet());
        verified.keySet().retainAll(ids);
        codecWatches.keySet().retainAll(ids);
        writerStoppedSince.keySet().retainAll(ids);
        sourceMissing.keySet().retainAll(ids);
        limitDelayedSince.keySet().retainAll(ids);
        unsupportedWithoutFile.keySet().retainAll(watched);
        lastControlled.keySet().retainAll(ids);
        lastStopSent.keySet().retainAll(ids);
        Duration left = CONTROL_BUDGET.minusNanos(nanos.getAsLong() - startedNanos);
        MediaCalls calls = new MediaCalls(left.compareTo(MIN_BUDGET) > 0 ? left : MIN_BUDGET);
        controlAll(targets.stream().filter(recording -> lastControlled.getOrDefault(recording.getId(), 0L) != round),
                calls);
        stopDelayed();
        if (!mediaClock.hasSampleSince(started)) {
            calls.sampleClock(); // 녹화가 없을 때도 시계 차이를 이어서 재야 신규 제한이 시작될 때 쓸 수 있다
        }
    }

    /** 오래 못 본 녹화부터. 응답하지 않는 방송도 본 것으로 쳐서 다음 회차에는 뒤로 간다. */
    private void controlAll(Stream<Recording> targets, MediaCalls calls) {
        forEach(targets.sorted(Comparator.comparing(recording -> lastControlled.getOrDefault(recording.getId(), 0L)))
                .toList(), Recording::getBroadcastId, recording -> control(recording, calls));
    }

    /**
     * 저장했지만 적용하지 못한 중지를 함께 보낸다(RC-D037). 오래 못 보낸 것부터 보내므로 이 회차에 이미 실패한 것은 맨 뒤에 다시 보낸다.
     * 코덱을 확인하는 중이면 확인이 끝난 뒤 {@link #control}이 멈추지만, 디스크가 위험하면 확인을 그만두고 여기서 함께 멈춘다. 끝난 방송은
     * 송출이 남았는지 봐야 해서 {@link #control}에 맡긴다.
     */
    private void applyStops() {
        if (disk.verdict().runningStop() != null) {
            codecWatches.clear();
        }
        List<Recording> pending = new ArrayList<>();
        forEach(recordings.findOpen().stream().filter(recording -> recording.isStopRequested()
                        && recording.getStopAppliedAt() == null && !codecWatches.containsKey(recording.getId()))
                .sorted(Comparator.comparing(recording -> lastStopSent.getOrDefault(recording.getId(), 0L))).toList(),
                Recording::getBroadcastId, recording -> {
                    if (!isOver(broadcasts.findStatus(recording.getBroadcastId()))) {
                        pending.add(recording);
                    }
                });
        MediaCalls calls = new MediaCalls(STOP_BUDGET);
        Map<Long, ControlResult> results = new ConcurrentHashMap<>();
        parallel.forEach(STOP_CONCURRENCY, pending, calls::isExhausted,
                recording -> results.put(recording.getId(), calls.addStop(recording.getStreamPathId())));
        forEach(pending.stream().filter(recording -> results.containsKey(recording.getId())).toList(),
                Recording::getBroadcastId, recording -> {
                    lastStopSent.put(recording.getId(), round);
                    if (recordStopResult(recording, results.get(recording.getId()))) {
                        writerStoppedSince.putIfAbsent(recording.getId(), nanos.getAsLong());
                    }
                });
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

    /**
     * LIVE인데 녹화가 없는 방송을 찾아 지켜본다(RC-D038). 녹화를 만들기 전에 Backend가 멈추고 이벤트와 Hook이 모두 유실돼도, MediaMTX는
     * 계속 파일을 쓰므로 한도와 디스크 보호가 필요하다. 실패하면 다음 주기에 같은 곳부터 읽는다.
     */
    private void watchUnrecorded() {
        try {
            List<Long> live = broadcasts.findLiveBroadcasts(lastLive, LIVE_PAGE).stream()
                    .map(LiveBroadcast::broadcastId).toList();
            if (!live.isEmpty()) {
                Set<Long> recorded = recordings.findRecordedBroadcastIds(live);
                live.stream().filter(id -> !recorded.contains(id)).forEach(watched::add);
            }
            lastLive = live.size() < LIVE_PAGE ? 0 : live.get(live.size() - 1);
        } catch (RuntimeException ex) {
            failures.warn("LIVE 방송 조회 실패(다음 주기에 다시 읽는다) " + ex.getClass().getName());
        }
    }

    private void findMissedFiles(long broadcastId, MediaCalls calls) {
        Optional<BroadcastStatusView> broadcast = broadcasts.findStatus(broadcastId);
        if (recordings.findByBroadcastId(broadcastId).isPresent()) {
            watched.remove(broadcastId);
            endedNanos.remove(broadcastId);
            return;
        }
        if (broadcast.isPresent()) {
            FolderListing listing = files.list(broadcast.get().streamPathId());
            if (!listing.files().isEmpty()) {
                ingest.registerNew(broadcast.get(), true, listing.files().stream().map(ObservedFile::file).toList(),
                        calls::sampleClock, endedNanos.get(broadcastId));
                watched.remove(broadcastId);
                endedNanos.remove(broadcastId);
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
        if (!calls.isExhausted()) {
            lastSearched.put(broadcastId, round);
        }
        MediaPath path = calls.findPath(broadcast.streamPathId());
        if (path.state() != MediaPath.State.PUBLISHING) {
            return;
        }
        FolderListing listing = files.list(broadcast.streamPathId());
        if (!listing.readable()) {
            // 앞선 파일이 있는지 모른다. 녹화 불가로 확정하지 않고, 신규 제한 중이면 송출 시작 시각으로 신규인지 가려 멈추기만 한다
            if (ingest.isAdmissionBlocked()) {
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
            if (recording.getBoundaryState() == BoundaryState.UNDETERMINED
                    && recording.getStopReason() != StopReason.UNSUPPORTED_CODEC && isLateFileWaitOver(recording.getId())
                    && segments.stream().noneMatch(RecordingSegment::isRegisteredAfterStop)) {
                store.resolveBoundary(recording.getId(), files.list(recording.getStreamPathId()));
            }
            return;
        }
        Usage usage = usageOf(segments);
        StopReason reason = usage.durationMs() >= properties.maxDuration().toMillis() ? StopReason.DURATION_LIMIT
                : usage.bytes() >= properties.maxBytes() ? StopReason.SIZE_LIMIT : disk.verdict().runningStop();
        // 파일을 보는 사이 닫혔을 수 있어 구간을 다시 읽는다
        if (reason != null
                && !isWaitingForNextFile(recording, reason, recordings.findSegments(recording.getId()), before)) {
            store.requestStop(recording.getId(), reason, files.list(recording.getStreamPathId()), usage);
        }
    }

    /**
     * 한도 중지를 미룰지(RC-D036 (6)). 구간이 나뉘면 앞 파일은 닫혔고 다음 파일은 첫 조각(1초)을 닫을 때 생긴다. 이때 멈추면 그 파일이 중지 뒤에
     * 나타나 경계를 정할 수 없다. 1시간 구간이 세 번 끝나는 때가 3시간 한도와 겹쳐 드물지 않다.
     *
     * <p>쓰는 중이던 파일이 방금 닫힌 것을 이 프로세스가 봤을 때 한 번만 미룬다. 그래서 재시작해도 다시 미루지 않는다. 그 파일을 본 지
     * 오래됐으면 이미 한도를 오래 넘겼을 수 있어 미루지 않는다(RC-D031 (2)의 30초). 디스크 위험도 미루지 않는다.
     */
    private boolean isWaitingForNextFile(Recording recording, StopReason reason, List<RecordingSegment> segments,
                                         Map<String, Observation> before) {
        if (reason != StopReason.DURATION_LIMIT && reason != StopReason.SIZE_LIMIT
                || disk.verdict().runningStop() != null
                || segments.stream().anyMatch(segment -> !segment.isClosed())) {
            return false;
        }
        long recordingId = recording.getId();
        long now = nanos.getAsLong();
        if (!limitDelayedSince.containsKey(recordingId) && segments.stream()
                .map(segment -> before.get(segment.getRelativePath()))
                .anyMatch(open -> open != null && now - open.seenNanos() <= SPLIT_SEEN_WITHIN.toNanos())) {
            limitDelayedSince.put(recordingId, now);
            log.info("구간이 나뉘는 중이라 한도 중지를 한 번 미룬다: broadcastId={}, reason={}", recording.getBroadcastId(), reason);
        }
        return limitDelayedSince.containsKey(recordingId) && !isDelayOver(recordingId);
    }

    private boolean isDelayOver(long recordingId) {
        return nanos.getAsLong() - limitDelayedSince.get(recordingId) >= NEXT_FILE_WAIT.toNanos();
    }

    /** 이 회차가 길어져 미룬 시간이 다 됐으면 다음 회차를 기다리지 않고 멈춘다. */
    private void stopDelayed() {
        if (limitDelayedSince.isEmpty()) {
            return;
        }
        List<Recording> expired = recordings.findOpen().stream().filter(recording -> !recording.isStopRequested()
                && limitDelayedSince.containsKey(recording.getId()) && isDelayOver(recording.getId())).toList();
        forEach(expired, Recording::getBroadcastId, recording -> enforce(recording, observations));
        if (!expired.isEmpty()) {
            applyStops();
        }
    }

    /**
     * 중지 전에 시작한 녹화의 파일이 모두 나타났다고 볼 수 있는지(RC-D036 (2)). 시간만으로는 부족하다. 녹화가 계속되면 새 파일도 계속 생기므로
     * 실제로 멈춘 것을 확인한 때부터 센다.
     */
    private boolean isLateFileWaitOver(long recordingId) {
        Long since = writerStoppedSince.get(recordingId);
        return since != null && nanos.getAsLong() - since >= ExistingFiles.LATE_FILE_WAIT.toNanos();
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
                    observations.put(path, new Observation(last.sizeBytes(), last.modifiedAt(), nanos.getAsLong(),
                            last.seenNanos(), last.grewAfterNanos()));
                }
                continue;
            }
            boolean same = last != null && last.sizeBytes() == now.sizeBytes()
                    && last.modifiedAt().equals(now.modifiedAt());
            growing |= last != null && !same;
            long seen = nanos.getAsLong();
            observations.put(path, new Observation(now.sizeBytes(), now.modifiedAt(), same ? last.sinceNanos() : seen,
                    seen, last == null ? null : now.sizeBytes() > last.sizeBytes() ? Long.valueOf(last.seenNanos())
                            : last.grewAfterNanos()));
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
        boolean asked = !calls.isExhausted();
        long before = lastControlled.getOrDefault(target.getId(), 0L);
        if (asked) {
            lastControlled.put(target.getId(), round);
        }
        // 종료를 확인한 뒤에 받은 "송출 없음"만 실제 송출 종료다. 순서가 반대면 그 사이 재연결했을 수 있다(RC-D025 (5))
        boolean endedBefore = isOver(broadcasts.findStatus(target.getBroadcastId()));
        MediaPath path = calls.findPath(target.getStreamPathId());
        if (!target.isStopRequested()) {
            checkCodec(target, path, calls);
        }
        boolean watching = watchCodec(target, path, asked, calls);
        Recording recording = reload(target);
        // 중지를 적용할지는 송출 조회보다 나중에 읽은 상태로 정한다. 먼저 읽은 상태로는 그 사이 끝난 방송에 설정을 더한다
        boolean over = isOver(broadcasts.findStatus(recording.getBroadcastId()));
        boolean stopped = stopConfirmed.contains(target.getId());
        if (!stopped && !watching && recording.isStopRequested() && recording.getStopConfigRemovedAt() == null
                && (!over || path.state() == MediaPath.State.PUBLISHING)) {
            if (calls.isExhausted() && !isUnanswered(path)) {
                lastControlled.put(target.getId(), before); // 조회하다 시간이 끝나 중지를 보내지 못했다. 다음 회차에 먼저 본다
            } else {
                stopped = recordStopResult(recording, calls.ensureStopped(recording.getStreamPathId()));
            }
        }
        boolean idle = path.state() == MediaPath.State.IDLE;
        if (stopped || idle && target.isStopRequested()) {
            writerStoppedSince.putIfAbsent(target.getId(), nanos.getAsLong());
        }
        closeSilentFiles(recording, idle || stopped);
        deleteExcess(recording);
        if (endedBefore && idle) {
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
     * @param asked 이번에 송출을 실제로 조회했는지. 시간이 없어 부르지 못한 것은 관찰 횟수로 세지 않는다
     * @return 아직 확인하는 중이면 true
     */
    private boolean watchCodec(Recording recording, MediaPath path, boolean asked, MediaCalls calls) {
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
        if (!asked || !watch.isDue(nanos.getAsLong())) {
            return true;
        }
        FolderListing listing = unanswered ? FolderListing.unreadable() : files.list(recording.getStreamPathId());
        if (!unanswered) {
            if (calls.isExhausted()) {
                return true;
            }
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

    /** 중지 요청의 결과를 기록하고, 중지 설정이 있음을 확인했는지 돌려준다. 매 회차 확인한다. MediaMTX가 재시작하면 설정이 사라지기 때문이다(RC-D025 (3)). */
    private boolean recordStopResult(Recording recording, ControlResult result) {
        if (result != ControlResult.DONE) {
            failures.warn("녹화 중지 적용 실패(다음 회차에 다시 요청한다) " + result, recording.getBroadcastId());
            return false;
        }
        if (recording.getStopAppliedAt() == null) {
            store.markStopApplied(recording.getId());
        }
        stopConfirmed.add(recording.getId());
        return true;
    }

    /** 완료 Hook이 없는 파일을 간접 증거로 마감한다(RC-D033 (1)). */
    private void closeSilentFiles(Recording recording, boolean writerStopped) {
        List<RecordingSegment> segments = recordings.findSegments(recording.getId());
        for (RecordingSegment segment : segments) {
            Observation seen = observations.get(segment.getRelativePath());
            if (segment.isClosed() || seen == null || nanos.getAsLong() - seen.sinceNanos() < STABLE.toNanos()
                    || !writerStopped && !isAnotherFileWritten(segments, seen)) {
                continue;
            }
            FileLookup now = files.find(segment.getRelativePath());
            if (now.isFound() && now.sizeBytes() == seen.sizeBytes() && now.modifiedAt().equals(seen.modifiedAt())) {
                store.close(recording.getId(), segment.getRelativePath(), CloseEvidence.INDIRECT, null, now);
            }
        }
    }

    /**
     * 이 파일이 멈춘 뒤에 다른 파일이 커졌는지. 한 경로의 녹화는 한 번에 한 파일만 쓰므로 그러면 실제 다음 구간이 생긴 것이다. 이름의 시각은
     * MediaMTX 시계가 뒤로 가면 순서가 뒤집혀 쓰지 않는다. 증거가 없으면 마감을 미루고 계속 관찰한다.
     */
    private boolean isAnotherFileWritten(List<RecordingSegment> segments, Observation stopped) {
        return segments.stream().filter(segment -> !segment.isClosed())
                .map(segment -> observations.get(segment.getRelativePath()))
                .anyMatch(other -> other != null && other.grewAfterNanos() != null
                        && other.grewAfterNanos() - stopped.sinceNanos() >= LAST_WRITE.toNanos());
    }

    private void deleteExcess(Recording recording) {
        if (!excess.delete(recording)) {
            failures.warn("초과 녹화 파일을 지우지 못했다", recording.getBroadcastId());
        }
    }

    private void finish(Recording target, MediaCalls calls) {
        long id = target.getId();
        if (target.isDeleted()) {
            store.finishDeleted(id); // 병합하지 않으므로 경계와 원본을 기다리지 않는다
        } else if (target.getIngestFinishedAt() == null) {
            Map<String, Instant> closings = recordings.findSegments(id).stream().filter(RecordingSegment::isClosed)
                    .collect(Collectors.toMap(RecordingSegment::getRelativePath, RecordingSegment::getClosedAt));
            FolderListing listing = files.list(target.getStreamPathId());
            if (target.getBoundaryState() == BoundaryState.UNDETERMINED && isLateFileWaitOver(id)) {
                store.settleBoundary(id, listing);
            }
            if (!listing.readable() || store.finishIngest(id, listing, closings)) {
                sourceMissing.remove(id);
            } else {
                failures.warn("등록한 녹화 파일이 폴더에 없어 수집을 끝낼 수 없다", target.getBroadcastId());
                countMissing(id, listing);
            }
        }
        Recording recording = reload(target);
        if (recording.getIngestFinishedAt() == null || !recording.isStopRequested()
                || recording.getStopConfigRemovedAt() != null
                || !recording.isDeleted() && hasExcessFile(recording)) { // 지운 녹화는 물리 정리가 모두 지운다
            return;
        }
        if (calls.findPath(recording.getStreamPathId()).state() != MediaPath.State.IDLE) {
            return; // 종료 직전에 허용된 연결이 늦게 시작했거나 확인하지 못했다. 설정을 남기고 다음 회차에 다시 본다
        }
        ControlResult result = calls.removeStop(recording.getStreamPathId());
        if (result != ControlResult.DONE) {
            failures.warn("녹화 중지 설정 제거 실패(다음 회차에 다시 요청한다) " + result, recording.getBroadcastId());
        } else if (calls.findPath(recording.getStreamPathId()).state() == MediaPath.State.IDLE) {
            // 마지막 확인과 삭제 사이에 시작한 송출이 없었다. 중지 설정으로 인증받은 연결은 삭제 뒤에는 MediaMTX가 거부한다.
            // 있었거나 모르면 제거로 기록하지 않아 다음 회차가 다시 멈추거나 확인한다
            store.markStopConfigRemoved(id);
        }
    }

    private boolean hasExcessFile(Recording recording) {
        return recordings.findSegments(recording.getId()).stream()
                .anyMatch(segment -> ExcessFiles.isUndeleted(recording, segment)
                        && files.find(segment.getRelativePath()).status() != FileLookup.Status.MISSING);
    }

    /**
     * 파일이 없음을 이어서 확인한 시간만 센다(RC-D066 (4)). 처음 확인한 때와 멈췄거나 읽지 못한 동안은 세지 않고, 검사가 밀린 사이도 한 간격에
     * 1분까지만 센다. 1분마다 저장하므로 재시작하면 최대 1분을 잃는다.
     */
    private void countMissing(long recordingId, FolderListing listing) {
        long now = nanos.getAsLong();
        MissingCount last = sourceMissing.get(recordingId);
        if (last == null) {
            sourceMissing.put(recordingId, new MissingCount(now, 0));
            return;
        }
        long confirmed = last.confirmedNanos() + Math.min(now - last.seenNanos(), MISSING_STEP.toNanos());
        if (confirmed >= MISSING_STEP.toNanos()) {
            store.addSourceMissing(recordingId, listing, Duration.ofNanos(confirmed));
            confirmed = 0;
        }
        sourceMissing.put(recordingId, new MissingCount(now, confirmed));
    }

    private Recording reload(Recording recording) {
        return recordings.findByBroadcastId(recording.getBroadcastId()).orElseThrow();
    }

    /** 끝났거나 삭제된 방송인지. */
    private static boolean isOver(Optional<BroadcastStatusView> broadcast) {
        return broadcast.isEmpty() || broadcast.get().status() == BroadcastState.ENDED;
    }

    /**
     * 한 회차 안에서 한 가지 일의 Control API 호출. 시간을 다 쓰거나 통신이 연달아 실패하면 부르지 않고 "모름"으로 답한다.
     * {@link #addStop}과 {@link #isExhausted}만 여러 스레드가 함께 부른다.
     */
    private final class MediaCalls {

        private final long startedNanos = nanos.getAsLong();
        private final Duration budget;
        private final AtomicInteger outages = new AtomicInteger();

        MediaCalls(Duration budget) {
            this.budget = budget;
        }

        MediaPath findPath(String streamPathId) {
            return call(() -> media.findPath(streamPathId), path -> path.state() == MediaPath.State.UNAVAILABLE,
                    MediaPath.of(MediaPath.State.UNAVAILABLE));
        }

        void sampleClock() {
            call(media::sampleClock, answered -> !answered, false);
        }

        /** 시작할지는 부르기 전에 {@link #isExhausted}로 정한다. 예외도 결과로 돌려줘 다른 방송의 요청에 영향을 주지 않는다. */
        ControlResult addStop(String streamPathId) {
            ControlResult result;
            try {
                result = media.addStop(streamPathId);
            } catch (RuntimeException ex) {
                failures.warn("녹화 중지 요청 실패 " + ex.getClass().getName());
                result = ControlResult.FAILED;
            }
            count(result == ControlResult.UNAVAILABLE);
            return result;
        }

        ControlResult ensureStopped(String streamPathId) {
            return call(() -> media.ensureStopped(streamPathId), result -> result == ControlResult.UNAVAILABLE,
                    ControlResult.UNAVAILABLE);
        }

        ControlResult removeStop(String streamPathId) {
            return call(() -> media.removeStop(streamPathId), result -> result == ControlResult.UNAVAILABLE,
                    ControlResult.UNAVAILABLE);
        }

        boolean isExhausted() {
            return outages.get() >= MAX_CONSECUTIVE_OUTAGES || nanos.getAsLong() - startedNanos >= budget.toNanos();
        }

        private <T> T call(Supplier<T> request, Predicate<T> isOutage, T fallback) {
            if (isExhausted()) {
                return fallback;
            }
            T result = request.get();
            count(isOutage.test(result));
            return result;
        }

        private void count(boolean outage) {
            outages.updateAndGet(before -> outage ? before + 1 : 0);
        }
    }
}
