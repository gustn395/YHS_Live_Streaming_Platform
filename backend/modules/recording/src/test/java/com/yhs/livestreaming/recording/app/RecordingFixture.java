package com.yhs.livestreaming.recording.app;

import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import com.yhs.livestreaming.broadcast.app.api.LiveBroadcast;
import com.yhs.livestreaming.broadcast.app.api.PublishAllowance;
import com.yhs.livestreaming.recording.domain.Recording;
import com.yhs.livestreaming.recording.domain.RecordingFile;
import com.yhs.livestreaming.recording.domain.RecordingSegment;
import java.io.InputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import org.springframework.beans.BeanUtils;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.ReflectionUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;

/** 수집·검사 서비스 테스트의 가짜 환경: 파일, MediaMTX, 방송, 저장소, 시계. */
final class RecordingFixture {

    static final String PATH = "0123456789abcdef0123456789abcdef";
    static final long BROADCAST = 10;
    static final Instant BOOT = Instant.parse("2026-12-27T09:00:00Z");
    private static final DateTimeFormatter NAME =
            DateTimeFormatter.ofPattern("uuuu-MM-dd_HH-mm-ss-SSSSSS'_Z.mp4'").withZone(ZoneOffset.UTC);

    final MutableClock clock = new MutableClock(BOOT);
    final FakeFiles files = new FakeFiles();
    final FakeMedia media = new FakeMedia();
    final InMemoryRecordings recordings = new InMemoryRecordings();
    final Map<String, BroadcastStatusView> broadcasts = new HashMap<>();
    final RecordingProperties properties;
    /** 서비스와 FakeMedia가 함께 쓴다. */
    MediaClock mediaClock;
    RecordingDiskMonitor disk;
    RecordingCapacityMonitor capacity;
    /** 다시보기의 집계 용량. 기준은 1,000바이트다. */
    long storedBytes;
    boolean capacityFails;
    int capacityQueries;
    RecordingStore store;
    RecordingIngestService ingest;
    RecordingInspectionService inspection;

    RecordingFixture() {
        this(Duration.ofHours(3), 4_000_000_000L);
    }

    RecordingFixture(Duration maxDuration, long maxBytes) {
        properties = new RecordingProperties(RecordingPropertiesTest.HOOK, RecordingPropertiesTest.STREAMING,
                RecordingPropertiesTest.API, null, null, null, null, null, null, null, maxDuration, maxBytes);
        start();
        recordings.createdAt = clock;
        broadcast(BroadcastState.LIVE);
        disk.check();
        media.sampleClock();
    }

    /** Backend를 다시 띄운다. 메모리에 있던 것은 사라지고 저장소·파일·MediaMTX는 남는다. */
    void restart() {
        start();
        disk.check();
    }

    private void start() {
        BroadcastQueryApi query = new Broadcasts();
        mediaClock = new MediaClock(clock::nanos);
        disk = new RecordingDiskMonitor(files, properties, clock::nanos);
        capacity = new RecordingCapacityMonitor(this::sumStoredBytes, 1_000, files, clock::nanos);
        store = new RecordingStore(recordings, transactions(), clock);
        ingest = new RecordingIngestService(query, files, disk, capacity, media, mediaClock, recordings, store);
        inspection = new RecordingInspectionService(query, files, media, disk, capacity, recordings, store, ingest,
                mediaClock, properties, clock, clock::nanos, this::inParallel);
    }

    /**
     * 병렬 요청을 한 스레드에서 흉내 낸다. 자리마다 시각을 따로 두고 가장 빨리 비는 자리가 다음 일을 맡으며, 끝나면 가장 늦은 자리의
     * 시각이 된다. 실제 스레드는 ParallelCallsTest가 본다.
     */
    private <T> void inParallel(int limit, List<T> items, BooleanSupplier exhausted, Consumer<T> work) {
        PriorityQueue<Duration> free = new PriorityQueue<>();
        Instant started = clock.now;
        Duration end = Duration.ZERO;
        for (int i = 0; i < Math.min(limit, items.size()); i++) {
            free.add(Duration.ZERO);
        }
        for (T item : items) {
            clock.moveTo(started.plus(free.remove()));
            if (exhausted.getAsBoolean()) {
                break;
            }
            work.accept(item);
            Duration done = Duration.between(started, clock.now);
            free.add(done);
            end = done.compareTo(end) > 0 ? done : end;
        }
        clock.moveTo(started.plus(end));
    }

    private long sumStoredBytes() {
        capacityQueries++;
        if (capacityFails) {
            throw new DataAccessResourceFailureException("db");
        }
        return storedBytes;
    }

    /** 1분 뒤 집계 용량이 기준에 닿고, 기존 파일 목록까지 모인 상태로 만든다. */
    void fillStorageAndList() {
        pass(Duration.ofSeconds(60));
        storedBytes = 1_000;
        capacity.check();
        pass(Duration.ofSeconds(60));
        capacity.check();
    }

    /** MediaMTX 시계의 지금. */
    Instant mediaNow() {
        return clock.instant().plus(media.skew);
    }

    /** 10초마다 시계를 재면서 시간을 보낸다. */
    void pass(Duration duration) {
        for (long left = duration.toSeconds(); left > 0; left -= 10) {
            clock.advance(Duration.ofSeconds(Math.min(left, 10)));
            media.sampleClock();
        }
    }

    /** 1분 뒤 디스크가 부족해져 신규 제한이 시작된다. */
    void block(long usable) {
        pass(Duration.ofSeconds(60));
        files.usable = OptionalLong.of(usable);
        disk.check();
    }

    /** 제한이 시작된 뒤 기존 파일 목록까지 모인 상태로 만든다(RC-D035 (8)). */
    void blockAndList(long usable) {
        block(usable);
        pass(Duration.ofSeconds(60));
        disk.check();
    }

    void broadcast(BroadcastState state) {
        broadcast(BROADCAST, PATH, state);
    }

    void broadcast(long id, String path, BroadcastState state) {
        broadcasts.put(path, new BroadcastStatusView(id, 20, state, null, path));
    }

    /** 시작 시각이 now인 파일을 만들고 이름을 돌려준다. */
    String writeFile(Instant start, long size) {
        return writeFile(PATH, start, size);
    }

    String writeFile(String path, Instant start, long size) {
        String relative = "live/" + path + "/" + NAME.format(start);
        files.put(relative, size, clock.instant());
        return relative;
    }

    HookResult created(String relative) {
        return ingest.segmentCreated(relative.substring(0, relative.lastIndexOf('/')), "/recordings/" + relative);
    }

    HookResult completed(String relative, String seconds) {
        return ingest.segmentCompleted(relative.substring(0, relative.lastIndexOf('/')), "/recordings/" + relative,
                seconds);
    }

    /** 10초 뒤의 주기 검사. */
    void tick() {
        clock.advance(Duration.ofSeconds(10));
        inspection.tick();
    }

    void ticks(int count) {
        for (int i = 0; i < count; i++) {
            tick();
        }
    }

    Recording recording() {
        return recordings.findByBroadcastId(BROADCAST).orElseThrow();
    }

    List<RecordingSegment> segments() {
        return recordings.findSegments(recording().getId());
    }

    static long order(Instant start) {
        return RecordingFile.fromName(PATH, NAME.format(start)).orElseThrow().startOrder();
    }

    private static PlatformTransactionManager transactions() {
        return new AbstractPlatformTransactionManager() {
            @Override
            protected Object doGetTransaction() {
                return new Object();
            }

            @Override
            protected void doBegin(Object transaction, org.springframework.transaction.TransactionDefinition definition) {
            }

            @Override
            protected void doCommit(DefaultTransactionStatus status) {
            }

            @Override
            protected void doRollback(DefaultTransactionStatus status) {
            }
        };
    }

    /** LIVE 목록 조회가 실패하는지. */
    boolean liveQueryFails;
    int liveQueries;

    final class Broadcasts implements BroadcastQueryApi {
        @Override
        public Optional<BroadcastStatusView> findStatus(long broadcastId) {
            return broadcasts.values().stream().filter(view -> view.broadcastId() == broadcastId).findFirst();
        }

        @Override
        public Optional<BroadcastStatusView> findStatusByStreamPathId(String streamPathId) {
            return Optional.ofNullable(broadcasts.get(streamPathId));
        }

        @Override
        public PublishAllowance checkPublishAllowance(long broadcastId, long memberId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<LiveBroadcast> findLiveBroadcasts(long afterBroadcastId, int limit) {
            liveQueries++;
            if (liveQueryFails) {
                throw new IllegalStateException("db");
            }
            return broadcasts.values().stream()
                    .filter(view -> view.status() == BroadcastState.LIVE && view.broadcastId() > afterBroadcastId)
                    .map(view -> new LiveBroadcast(view.broadcastId(), null))
                    .sorted(Comparator.comparingLong(LiveBroadcast::broadcastId)).limit(limit).toList();
        }
    }

    static final class MutableClock extends Clock {
        private Instant now;
        private long nanos;

        MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration duration) {
            now = now.plus(duration);
            nanos += duration.toNanos();
        }

        /** 두 시계를 함께 옮긴다. 병렬로 하는 일을 흉내 낼 때만 뒤로 간다. */
        private void moveTo(Instant target) {
            advance(Duration.between(now, target));
        }

        /** 벽시계만 바뀐다. 단조 시계는 그대로다. */
        void jump(Duration duration) {
            now = now.plus(duration);
        }

        long nanos() {
            return nanos;
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }

    static final class FakeFiles implements RecordingFiles {
        final TreeMap<String, FileLookup> content = new TreeMap<>();
        OptionalLong usable = OptionalLong.of(100_000_000_000L);
        boolean readable = true;
        final Set<String> unreadable = new HashSet<>();
        /** 읽지 못하는 폴더의 경로 식별자. */
        final Set<String> unreadableFolders = new HashSet<>();
        final Set<String> rejected = new HashSet<>();
        final List<String> deleted = new ArrayList<>();
        int listings;
        Runnable onList = () -> { };
        Runnable onFind = () -> { };
        /** 전체 목록 조회가 끝까지 성공하는지. */
        boolean complete = true;
        int fullListings;
        Runnable onListAll = () -> { };

        void put(String path, long size, Instant modifiedAt) {
            content.put(path, FileLookup.found(size, modifiedAt));
        }

        @Override
        public OptionalLong usableBytes() {
            return usable;
        }

        @Override
        public FolderListing list(String streamPathId) {
            listings++;
            if (!readable || unreadableFolders.contains(streamPathId)) {
                return FolderListing.unreadable();
            }
            String directory = RecordingFile.directoryOf(streamPathId) + "/";
            FolderListing listing = FolderListing.of(content.entrySet().stream()
                    .filter(entry -> entry.getKey().startsWith(directory))
                    .map(entry -> new ObservedFile(RecordingFile.fromName(streamPathId,
                            entry.getKey().substring(directory.length())).orElseThrow(), entry.getValue().sizeBytes(),
                            entry.getValue().modifiedAt()))
                    .toList());
            onList.run();
            return listing;
        }

        @Override
        public Optional<Set<String>> listFolders() {
            return !readable ? Optional.empty() : Optional.of(content.keySet().stream()
                    .filter(path -> path.startsWith("live/")).map(path -> path.split("/")[1])
                    .collect(Collectors.toSet()));
        }

        @Override
        public Optional<Set<String>> listAll() {
            fullListings++;
            Set<String> found = Set.copyOf(content.keySet());
            onListAll.run();
            return readable && complete ? Optional.of(found) : Optional.empty();
        }

        @Override
        public FileLookup find(String relativePath) {
            onFind.run();
            if (rejected.contains(relativePath)) {
                return FileLookup.rejected();
            }
            return !readable || unreadable.contains(relativePath) ? FileLookup.unreadable()
                    : content.getOrDefault(relativePath, FileLookup.missing());
        }

        @Override
        public InputStream open(String relativePath) {
            throw new UnsupportedOperationException("수집은 내용을 읽지 않는다");
        }

        @Override
        public DeleteResult delete(String relativePath, long expectedSize, Instant expectedModifiedAt) {
            FileLookup now = find(relativePath);
            return switch (now.status()) {
                case UNREADABLE, REJECTED -> DeleteResult.FAILED;
                case MISSING -> DeleteResult.MISSING;
                case FOUND -> {
                    if (now.sizeBytes() != expectedSize || !now.modifiedAt().equals(expectedModifiedAt)) {
                        yield DeleteResult.CHANGED;
                    }
                    content.remove(relativePath);
                    deleted.add(relativePath);
                    yield DeleteResult.DELETED;
                }
            };
        }
    }

    final class FakeMedia implements RecordingMediaControl {
        final Map<String, MediaPath> paths = new HashMap<>();
        final Set<String> stopped = new HashSet<>();
        final List<String> calls = new ArrayList<>();
        ControlResult stopResult = ControlResult.DONE;
        /** 방송마다 다른 중지 응답. 없으면 stopResult다. */
        final Map<String, ControlResult> stopResults = new HashMap<>();
        ControlResult removeResult = ControlResult.DONE;
        Runnable onCall = () -> { };
        /** MediaMTX 시계가 앞선 정도. */
        Duration skew = Duration.ZERO;
        /** 시계를 잴 수 있는 응답을 주는지. */
        boolean dated = true;

        private void answer() {
            onCall.run();
            if (dated) {
                mediaClock.record(mediaNow().truncatedTo(ChronoUnit.SECONDS), clock.nanos(), clock.nanos());
            }
        }

        @Override
        public boolean sampleClock() {
            calls.add("clock");
            answer();
            return true;
        }

        @Override
        public boolean hasStop(String streamPathId) {
            throw new UnsupportedOperationException("수집은 확인만 하는 조회를 쓰지 않는다");
        }

        @Override
        public Optional<PathListing> listPaths() {
            throw new UnsupportedOperationException("수집은 목록 조회를 쓰지 않는다");
        }

        @Override
        public MediaPath findPath(String streamPathId) {
            calls.add("find " + streamPathId);
            MediaPath result = paths.getOrDefault(streamPathId, MediaPath.of(MediaPath.State.IDLE));
            answer();
            return result;
        }

        @Override
        public ControlResult ensureStopped(String streamPathId) {
            calls.add("stop " + streamPathId);
            answer();
            ControlResult result = stopResults.getOrDefault(streamPathId, stopResult);
            if (!stopped.contains(streamPathId) && result != ControlResult.UNAVAILABLE) {
                answer(); // 없으면 더하는 요청이 한 번 더 나간다
            }
            if (result == ControlResult.DONE) {
                stopped.add(streamPathId);
            }
            return result;
        }

        String lastCall() {
            return calls.get(calls.size() - 1);
        }

        /** 설정 추가부터 보낸다. 실제 클라이언트처럼 처음이면 HTTP 한 번, 이미 있으면 확인까지 두 번이다. */
        @Override
        public ControlResult addStop(String streamPathId) {
            calls.add("add " + streamPathId);
            boolean existed = stopped.contains(streamPathId);
            answer();
            ControlResult result = stopResults.getOrDefault(streamPathId, stopResult);
            if (result == ControlResult.DONE && existed) {
                answer();
            } else if (result == ControlResult.DONE) {
                stopped.add(streamPathId);
            }
            return result;
        }

        @Override
        public ControlResult removeStop(String streamPathId) {
            calls.add("remove " + streamPathId);
            answer();
            if (removeResult == ControlResult.DONE) {
                stopped.remove(streamPathId);
            }
            return removeResult;
        }

        long count(String prefix) {
            return calls.stream().filter(call -> call.startsWith(prefix)).count();
        }
    }

    static final class InMemoryRecordings implements RecordingRepository {
        final Map<Long, Recording> rows = new TreeMap<>();
        final List<RecordingSegment> segments = new ArrayList<>();
        private long nextId = 1;

        @Override
        public void insertIfAbsent(Recording recording) {
            if (findByBroadcastId(recording.getBroadcastId()).isEmpty()) {
                ReflectionTestUtils.setField(recording, "id", nextId);
                rows.put(nextId++, recording);
            }
        }

        @Override
        public Optional<Recording> findById(long id) {
            return Optional.ofNullable(rows.get(id));
        }

        @Override
        public Optional<Recording> findByBroadcastId(long broadcastId) {
            return rows.values().stream().filter(row -> row.getBroadcastId() == broadcastId).findFirst();
        }

        @Override
        public Optional<Recording> findByStreamPathId(String streamPathId) {
            return rows.values().stream().filter(row -> row.getStreamPathId().equals(streamPathId)).findFirst();
        }

        @Override
        public Set<Long> findRecordedBroadcastIds(Collection<Long> broadcastIds) {
            recordedQueries++;
            return rows.values().stream().map(Recording::getBroadcastId).filter(broadcastIds::contains)
                    .collect(Collectors.toSet());
        }

        int recordedQueries;

        @Override
        public Optional<Recording> lockByBroadcastId(long broadcastId) {
            return findByBroadcastId(broadcastId);
        }

        @Override
        public Optional<Recording> lockById(long id) {
            return Optional.ofNullable(rows.get(id));
        }

        @Override
        public List<Recording> findOpen() {
            return rows.values().stream().filter(row -> row.getIngestFinishedAt() == null
                    || row.isStopRequested() && row.getStopConfigRemovedAt() == null).toList();
        }

        /** 실제 DB처럼 읽은 때의 값을 돌려준다. 같은 객체를 주면 옛 목록으로 판정하는 결함이 보이지 않는다. */
        @Override
        public List<RecordingSegment> findSegments(long recordingId) {
            return segments.stream().filter(segment -> segment.getRecordingId() == recordingId)
                    .sorted(Comparator.comparingLong(RecordingSegment::getStartOrder))
                    .map(InMemoryRecordings::copy).toList();
        }

        private static RecordingSegment copy(RecordingSegment source) {
            RecordingSegment copy = BeanUtils.instantiateClass(RecordingSegment.class);
            ReflectionUtils.shallowCopyFieldState(source, copy);
            return copy;
        }

        @Override
        public RecordingSegment save(RecordingSegment segment) {
            if (segment.getId() == null) {
                ReflectionTestUtils.setField(segment, "id", nextId++);
                ReflectionTestUtils.setField(segment, "createdAt", createdAt.instant());
            }
            segments.removeIf(saved -> saved.getId().equals(segment.getId()));
            segments.add(copy(segment));
            return segment;
        }

        Clock createdAt = Clock.fixed(BOOT, ZoneOffset.UTC);
    }
}
