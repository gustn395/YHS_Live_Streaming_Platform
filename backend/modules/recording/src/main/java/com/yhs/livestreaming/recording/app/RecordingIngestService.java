package com.yhs.livestreaming.recording.app;

import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import com.yhs.livestreaming.recording.domain.CloseEvidence;
import com.yhs.livestreaming.recording.domain.Recording;
import com.yhs.livestreaming.recording.domain.RecordingFile;
import com.yhs.livestreaming.recording.domain.RecordingSegment;
import com.yhs.livestreaming.recording.domain.StopReason;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * MediaMTX 녹화 Hook이 알린 파일을 녹화와 구간으로 등록한다(RC-D026·RC-D027·RC-D033). 도착 순서와 횟수에 상관없이 결과가 같다.
 * Hook은 힌트이고 사실은 파일이다: 파일이 있는지 확인하고 순서는 파일 이름의 시각으로 정한다.
 */
@Service
public class RecordingIngestService {

    private static final Logger log = LoggerFactory.getLogger(RecordingIngestService.class);
    private static final double MAX_SECONDS = Duration.ofHours(24).toSeconds();

    private final BroadcastQueryApi broadcasts;
    private final RecordingFiles files;
    private final RecordingDiskMonitor disk;
    private final RecordingCapacityMonitor capacity;
    private final RecordingMediaControl media;
    private final MediaClock mediaClock;
    private final RecordingRepository recordings;
    private final RecordingStore store;

    public RecordingIngestService(BroadcastQueryApi broadcasts, RecordingFiles files, RecordingDiskMonitor disk,
                                  RecordingCapacityMonitor capacity, RecordingMediaControl media, MediaClock mediaClock,
                                  RecordingRepository recordings, RecordingStore store) {
        this.broadcasts = broadcasts;
        this.files = files;
        this.disk = disk;
        this.capacity = capacity;
        this.media = media;
        this.mediaClock = mediaClock;
        this.recordings = recordings;
        this.store = store;
    }

    public HookResult segmentCreated(String mediaPath, String segmentPath) {
        return handle(mediaPath, segmentPath, false, null);
    }

    /** @param durationSeconds MediaMTX가 보낸 길이(초). 쓸 수 없는 값이면 추정값으로 대신한다 */
    public HookResult segmentCompleted(String mediaPath, String segmentPath, String durationSeconds) {
        return handle(mediaPath, segmentPath, true, parseSeconds(durationSeconds));
    }

    private HookResult handle(String mediaPath, String segmentPath, boolean completed, Duration duration) {
        Optional<RecordingFile> parsed = RecordingFile.fromHook(mediaPath, segmentPath);
        if (parsed.isEmpty()) {
            log.warn("녹화 Hook 거부: 경로 형식이 다르다");
            return HookResult.INVALID;
        }
        RecordingFile file = parsed.get();
        Optional<BroadcastStatusView> mapped = broadcasts.findStatusByStreamPathId(file.streamPathId());
        if (mapped.isEmpty()) {
            log.warn("녹화 Hook의 방송을 찾을 수 없다(파일은 정리 대상으로 남긴다): startOrder={}", file.startOrder());
            return HookResult.UNMAPPED;
        }
        BroadcastStatusView broadcast = mapped.get();
        if (broadcast.status() == BroadcastState.READY) {
            return HookResult.RETRY; // 송출은 시작됐지만 LIVE 전이가 아직이다
        }
        Optional<RecordingSegment> known = find(broadcast.broadcastId(), file);
        if (known.isPresent() && (!completed || known.get().getCloseEvidence() == CloseEvidence.HOOK
                || known.get().getExcessDeletedAt() != null || isKeptByPublication(broadcast, known.get()))) {
            return HookResult.HANDLED;
        }
        FileLookup lookup = files.find(file.relativePath());
        if (lookup.status() == FileLookup.Status.REJECTED) {
            log.warn("녹화 Hook 거부: 녹화 루트 안의 일반 파일이 아니다. broadcastId={}", broadcast.broadcastId());
            return HookResult.INVALID;
        }
        // 생성 Hook은 폴더를 읽지 못해도 받는다. 그래야 RECORDING_ROOT가 없을 때도 신규 녹화를 멈출 수 있다
        if (completed ? !lookup.isFound() : lookup.status() == FileLookup.Status.MISSING) {
            log.warn("녹화 Hook이 알린 파일을 확인하지 못했다. RECORDING_ROOT가 MediaMTX의 녹화 폴더와 같은지 확인한다: broadcastId={}, {}",
                    broadcast.broadcastId(), lookup.status());
            return HookResult.RETRY;
        }
        register(broadcast, file);
        if (completed) {
            long recordingId = recordings.findByBroadcastId(broadcast.broadcastId()).orElseThrow().getId();
            store.close(recordingId, file.relativePath(), CloseEvidence.HOOK, duration, lookup);
        }
        return HookResult.HANDLED;
    }

    /** 공개한 녹화에 담긴 원본인지. 값이 고정됐고 파일은 이미 지웠을 수 있어 완료 Hook으로 할 일이 없다(RC-D054). */
    private boolean isKeptByPublication(BroadcastStatusView broadcast, RecordingSegment segment) {
        return !segment.isRegisteredAfterPublish()
                && recordings.findByBroadcastId(broadcast.broadcastId()).filter(Recording::hasBeenPublished).isPresent();
    }

    private Optional<RecordingSegment> find(long broadcastId, RecordingFile file) {
        return recordings.findByBroadcastId(broadcastId).map(Recording::getId).map(recordings::findSegments)
                .orElseGet(List::of).stream()
                .filter(segment -> segment.getRelativePath().equals(file.relativePath())).findFirst();
    }

    private void register(BroadcastStatusView broadcast, RecordingFile file) {
        if (recordings.findByBroadcastId(broadcast.broadcastId()).isPresent()) {
            store.register(broadcast, Admission.allowed(), List.of(file));
            return;
        }
        // 첫 등록이면 Hook을 놓친 앞선 파일도 함께 본다. 그 파일이 제한 전에 시작됐으면 기존 녹화다
        FolderListing listing = files.list(broadcast.streamPathId());
        List<RecordingFile> found = new ArrayList<>(listing.files().stream()
                .map(ObservedFile::file).filter(other -> !other.equals(file)).toList());
        found.add(file);
        registerNew(broadcast, listing.readable(), found, media::sampleClock, null);
    }

    /**
     * 찾은 파일로 새 녹화를 만든다. sampleClock은 신규 제한 중일 때만 부른다.
     *
     * @param endedNanos 방송이 끝난 때(단조 시계). 끝나지 않았거나 모르면 null
     */
    void registerNew(BroadcastStatusView broadcast, boolean folderRead, List<RecordingFile> found, Runnable sampleClock,
                     Long endedNanos) {
        store.register(broadcast, admissionOf(found.stream().map(RecordingFile::startedAt).toList(),
                block -> folderRead && found.stream().allMatch(block::isCreatedAfter), sampleClock, endedNanos), found);
    }

    /** 폴더를 읽지 못해 송출 시작 시각만 아는 방송. 앞선 파일이 있는지 몰라 녹화 불가로 확정하지 않는다. */
    Admission admissionOfUnreadFolder(Instant availableAt, Runnable sampleClock) {
        return admissionOf(List.of(availableAt), block -> false, sampleClock, null);
    }

    /**
     * 신규 제한 중에 만드는 녹화를 허용할지 정한다(RC-D026 (4), RC-D030, RC-D035). 하나라도 제한 전에 시작했으면 기존 녹화라 허용한다. 모두
     * 제한 뒤에 시작했음이 시각과 파일 목록 양쪽으로 분명할 때만 담을 영상이 없다고 확정한다. 기동 전에 바뀐 시계는 알 수 없어 시각만으로는
     * 확정하지 않는다. 가릴 수 없으면 녹화는 멈추고 파일은 남긴다. 디스크와 다시보기 용량은 따로 판정해 하나라도 막으면 막는다(RC-D055 (5)).
     * 이유는 디스크를 먼저 적는다.
     *
     * @param startedAt    MediaMTX 시계의 시작 시각
     * @param createdAfter 찾은 파일이 모두 제한 뒤에 만들어졌음을 확인했는지
     */
    private Admission admissionOf(List<Instant> startedAt, Predicate<AdmissionBlock> createdAfter,
                                  Runnable sampleClock, Long endedNanos) {
        List<AdmissionBlock> blocks = admissionBlocks().stream()
                .filter(block -> endedNanos == null || endedNanos - block.since() >= 0).toList();
        if (blocks.isEmpty()) {
            return Admission.allowed();
        }
        long seen = mediaClock.now();
        sampleClock.run();
        StopReason reason = null;
        boolean proven = false;
        for (AdmissionBlock block : blocks) {
            Set<MediaClock.Order> orders = startedAt.stream()
                    .map(started -> mediaClock.judge(started, block.since(), seen)).collect(Collectors.toSet());
            if (!orders.contains(MediaClock.Order.BEFORE)) {
                reason = reason == null ? block.reason() : reason;
                proven |= createdAfter.test(block) && orders.equals(Set.of(MediaClock.Order.AFTER));
            }
        }
        return reason == null ? Admission.allowed() : Admission.rejected(reason, proven);
    }

    private List<AdmissionBlock> admissionBlocks() {
        return Stream.of(disk.admissionBlock(), capacity.admissionBlock()).flatMap(Optional::stream).toList();
    }

    /** 지금 신규 녹화를 제한하고 있는지. */
    boolean isAdmissionBlocked() {
        return !admissionBlocks().isEmpty();
    }

    private static Duration parseSeconds(String value) {
        if (value == null) {
            return null;
        }
        try {
            double seconds = Double.parseDouble(value);
            return seconds >= 0 && seconds <= MAX_SECONDS ? Duration.ofNanos((long) (seconds * 1_000_000_000)) : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
