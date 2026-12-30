package com.yhs.livestreaming.recording.app;

import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import com.yhs.livestreaming.recording.domain.Boundary;
import com.yhs.livestreaming.recording.domain.BoundaryState;
import com.yhs.livestreaming.recording.domain.CloseEvidence;
import com.yhs.livestreaming.recording.domain.HoldReason;
import com.yhs.livestreaming.recording.domain.Inclusion;
import com.yhs.livestreaming.recording.domain.Recording;
import com.yhs.livestreaming.recording.domain.RecordingFile;
import com.yhs.livestreaming.recording.domain.RecordingSegment;
import com.yhs.livestreaming.recording.domain.StopReason;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 녹화 상태를 바꾸는 짧은 트랜잭션 모음(RC-D026 (2)). 모두 녹화 행을 먼저 잠그고 현재 상태를 다시 본 뒤에만 반영한다. 파일 조회와
 * Control API 호출은 호출자가 트랜잭션 밖에서 하고 결과만 넘긴다. 그래서 늦게 온 결과가 그 사이 바뀐 상태를 되돌리지 않는다.
 */
@Component
public class RecordingStore {

    private static final Logger log = LoggerFactory.getLogger(RecordingStore.class);

    /** 등록한 파일이 없는 것을 이만큼 확인하면 기다리지 않는다. */
    private static final Duration SOURCE_MISSING_LIMIT = Duration.ofHours(24);

    /** 누적 녹화 시간과 원본 크기. */
    public record Usage(long durationMs, long bytes) {
    }

    private final RecordingRepository recordings;
    private final TransactionTemplate transaction;
    private final Clock clock;

    public RecordingStore(RecordingRepository recordings, PlatformTransactionManager transactions, Clock clock) {
        this.recordings = recordings;
        this.transaction = new TransactionTemplate(transactions);
        this.clock = clock;
    }

    /**
     * 녹화가 없으면 만들고, 등록되지 않은 파일을 구간으로 더한다. 동시에 불러도 먼저 저장된 허용 여부가 남는다.
     */
    public void register(BroadcastStatusView broadcast, Admission admission, Collection<RecordingFile> files) {
        transaction.executeWithoutResult(status -> {
            Optional<Recording> existing = recordings.lockByBroadcastId(broadcast.broadcastId());
            if (existing.isEmpty()) {
                recordings.insertIfAbsent(admission.isAllowed()
                        ? Recording.start(broadcast.broadcastId(), broadcast.ownerId(), broadcast.streamPathId())
                        : Recording.rejected(broadcast.broadcastId(), broadcast.ownerId(), broadcast.streamPathId(),
                                admission.rejection(), admission.boundary(), clock.instant()));
                existing = recordings.lockByBroadcastId(broadcast.broadcastId());
            }
            addMissing(existing.orElseThrow(), files);
        });
    }

    /** 파일 없이 미지원 코덱이 확인된 방송의 이유를 남긴다. 이미 녹화가 있으면 아무것도 하지 않는다. */
    public void registerUnsupported(BroadcastStatusView broadcast) {
        transaction.executeWithoutResult(status -> {
            Recording recording = Recording.start(broadcast.broadcastId(), broadcast.ownerId(),
                    broadcast.streamPathId());
            recording.requestStop(StopReason.UNSUPPORTED_CODEC, Boundary.none(), 0, 0, clock.instant());
            recordings.insertIfAbsent(recording);
        });
    }

    public void addFiles(long recordingId, Collection<RecordingFile> files) {
        locked(recordingId, recording -> addMissing(recording, files));
    }

    /** 구간을 마감한다. 이미 마감됐으면 그대로 둔다. */
    public void close(long recordingId, String relativePath, CloseEvidence evidence, Duration reported, FileLookup file) {
        locked(recordingId, recording -> segment(recording, relativePath)
                .filter(segment -> !isFrozen(recording, segment)).ifPresent(segment -> {
            boolean unchanged = segment.matches(file.sizeBytes(), file.modifiedAt());
            if (segment.close(evidence, reported, file.sizeBytes(), file.modifiedAt(), clock.instant())) {
                recordings.save(segment);
                if (!unchanged) {
                    reopenIngest(recording, segment);
                }
            }
        }));
    }

    /**
     * 중지 의도를 저장한다. 폴더를 읽은 뒤 저장하기 전에 생긴 파일이 있을 수 있어 경계는 늘 미확정으로 시작하고, {@link #resolveBoundary}나
     * {@link #resolveCodecBoundary}가 정한다(RC-D036 (2)). 여기까지 등록된 구간은 중지 전에 등록된 것으로 남는다.
     */
    public void requestStop(long recordingId, StopReason reason, FolderListing listing, Usage usage) {
        locked(recordingId, recording -> {
            if (recording.isStopRequested() || recording.isPostprocessed()) {
                return;
            }
            addMissing(recording, filesOf(listing));
            recording.requestStop(reason, Boundary.undetermined(), usage.durationMs(), usage.bytes(), clock.instant());
            log.info("녹화 중지 결정: broadcastId={}, reason={}, durationMs={}, bytes={}", recording.getBroadcastId(),
                    reason, usage.durationMs(), usage.bytes());
        });
    }

    /**
     * 미확정 경계를 정한다(RC-D036 (2)). 시각은 쓰지 않는다. 중지 전에 등록된 구간은 확실한 포함 대상이고, 그 밖의 파일이 하나도 없을 때만
     * 확정한다. 있으면 언제 시작됐는지 증명할 수 없어 미확정으로 둔다. 폴더를 읽은 뒤 늦은 Hook이 먼저 등록한 파일도 잠근 뒤에 다시 본다.
     *
     * @param listing 녹화가 실제로 멈춘 것을 확인하고 {@link ExistingFiles#LATE_FILE_WAIT}이 지난 뒤에 읽은 폴더
     */
    public void resolveBoundary(long recordingId, FolderListing listing) {
        if (!listing.readable()) {
            return;
        }
        locked(recordingId, recording -> {
            if (recording.getBoundaryState() != BoundaryState.UNDETERMINED
                    || recording.getStopReason() == StopReason.UNSUPPORTED_CODEC) {
                return;
            }
            addMissing(recording, filesOf(listing));
            resolveIfProven(recording, recordings.findSegments(recordingId));
        });
    }

    private static void resolveIfProven(Recording recording, List<RecordingSegment> segments) {
        if (segments.stream().noneMatch(RecordingSegment::isRegisteredAfterStop)) {
            recording.resolveBoundary(lastOf(segments));
        }
    }

    /**
     * 방송과 송출이 끝난 뒤에도 미확정인 경계를 끝낸다(RC-D061). 증명할 수 있으면 그대로 확정하고, 없으면 중지 전에 등록된 파일까지만 넣는다. 그런
     * 파일이 없으면 허용한 녹화는 보류하고, 허용하지 않은 녹화는 담을 영상이 없는 것으로 정한다(RC-D066 (1)). 파일은 지우지 않는다.
     *
     * @param listing {@link #resolveBoundary}와 같은 조건에서 읽은 폴더
     */
    public void settleBoundary(long recordingId, FolderListing listing) {
        if (!listing.readable()) {
            return;
        }
        locked(recordingId, recording -> {
            if (recording.getBoundaryState() != BoundaryState.UNDETERMINED || recording.getIngestFinishedAt() != null) {
                return;
            }
            addMissing(recording, filesOf(listing));
            List<RecordingSegment> segments = recordings.findSegments(recordingId);
            if (recording.getStopReason() != StopReason.UNSUPPORTED_CODEC) {
                resolveIfProven(recording, segments);
            }
            List<RecordingSegment> certain = segments.stream().filter(segment -> !segment.isRegisteredAfterStop())
                    .toList();
            boolean settled = !recording.isAdmitted() ? recording.forceBoundary(Boundary.none())
                    : !certain.isEmpty() ? recording.forceBoundary(lastOf(certain))
                    : isSettled(segments, listing) && recording.finishIngestHeld(HoldReason.BOUNDARY_UNKNOWN,
                            UUID.randomUUID().toString(), clock.instant());
            if (settled) {
                log.warn("녹화 경계를 증명하지 못한 채 끝낸다. 증명할 수 없는 파일은 남긴다: broadcastId={}, boundary={}, files={}, certain={}",
                        recording.getBroadcastId(), recording.getBoundaryState(), segments.size(), certain.size());
            }
        });
    }

    /** 폴더에 있는 파일이 모두 마감할 때 그대로인지. 없는 파일은 보지 않는다. */
    private static boolean isSettled(List<RecordingSegment> segments, FolderListing listing) {
        Map<String, ObservedFile> present = byPath(listing);
        return segments.stream().map(segment -> Optional.ofNullable(present.get(segment.getRelativePath()))
                .map(file -> segment.matches(file.sizeBytes(), file.modifiedAt())).orElse(true)).allMatch(same -> same);
    }

    private static Map<String, ObservedFile> byPath(FolderListing listing) {
        return listing.files().stream()
                .collect(Collectors.toMap(observed -> observed.file().relativePath(), Function.identity()));
    }

    /**
     * 등록한 파일이 폴더에 없는 시간을 더한다(RC-D060 (2)). 24시간이 되면 병합할 파일이 없어진 녹화는 유실로 보류하고, 병합하지 않을 파일만
     * 없어졌으면 수집을 끝낸다. 남은 파일은 지우지 않는다.
     *
     * @param confirmed 폴더를 정상으로 읽고 없음을 이어서 확인한 시간
     */
    public void addSourceMissing(long recordingId, FolderListing listing, Duration confirmed) {
        locked(recordingId, recording -> {
            Set<String> present = byPath(listing).keySet();
            List<RecordingSegment> segments = recordings.findSegments(recordingId);
            List<RecordingSegment> missing = segments.stream().filter(segment -> segment.getExcessDeletedAt() == null
                    && !present.contains(segment.getRelativePath())).toList();
            if (!listing.readable() || recording.getIngestFinishedAt() != null || missing.isEmpty()
                    || recording.addSourceMissing(confirmed) < SOURCE_MISSING_LIMIT.toMillis()
                    || !isSettled(segments, listing)) {
                return;
            }
            boolean lost = missing.stream().anyMatch(segment -> recording.inclusionOf(segment) == Inclusion.INCLUDED);
            if (lost ? recording.finishIngestHeld(HoldReason.LOST, UUID.randomUUID().toString(), clock.instant())
                    : recording.finishIngest(clock.instant())) {
                log.warn("등록한 녹화 파일이 24시간 동안 없어 기다리지 않는다: broadcastId={}, missing={}, withheld={}",
                        recording.getBroadcastId(), missing.size(), lost);
            }
        });
    }

    /**
     * 미지원 코덱으로 멈춘 녹화의 경계를 정한다(RC-D034 (5), RC-D035 (9)). 그 연결이 쓴 파일만 빼고, 나머지가 모두 중지 전에 등록됐고 그
     * 연결보다 앞설 때만 확정한다. 시계가 뒤로 가서 순서가 섞이면 경계 하나로 가를 수 없어 미확정으로 둔다.
     *
     * @param writtenPath    그 연결이 쓰는 것을 확인한 파일. 쓰는 파일이 없으면 null
     * @param availableOrder 그 연결이 시작된 때의 순서 값
     */
    public void resolveCodecBoundary(long recordingId, FolderListing listing, String writtenPath, long availableOrder) {
        locked(recordingId, recording -> {
            if (recording.getBoundaryState() != BoundaryState.UNDETERMINED
                    || recording.getStopReason() != StopReason.UNSUPPORTED_CODEC || !listing.readable()) {
                return;
            }
            addMissing(recording, filesOf(listing));
            Optional<RecordingSegment> written = segment(recording, writtenPath);
            boolean writerFits = writtenPath == null || written
                    .filter(segment -> !segment.isClosed() && segment.getStartOrder() >= availableOrder).isPresent();
            List<RecordingSegment> earlier = recordings.findSegments(recordingId).stream()
                    .filter(segment -> !segment.getRelativePath().equals(writtenPath)).toList();
            if (writerFits && earlier.stream().allMatch(segment -> !segment.isRegisteredAfterStop()
                    && segment.getStartOrder() < availableOrder)) {
                recording.resolveBoundary(lastOf(earlier));
            }
        });
    }

    public void markStopApplied(long recordingId) {
        locked(recordingId, recording -> recording.markStopApplied(clock.instant()));
    }

    public void markStopConfigRemoved(long recordingId) {
        locked(recordingId, recording -> recording.markStopConfigRemoved(clock.instant()));
    }

    public void markExcessDeleted(long recordingId, String relativePath) {
        locked(recordingId, recording -> segment(recording, relativePath)
                .filter(segment -> recording.inclusionOf(segment) == Inclusion.EXCESS && segment.isClosed())
                .ifPresent(segment -> {
                    segment.markExcessDeleted(clock.instant());
                    recordings.save(segment);
                }));
    }

    /**
     * 마감 뒤 바뀐 파일의 마감을 취소한다. 파일을 본 뒤에 새로 마감된 구간은 건드리지 않는다.
     *
     * @param closedAt 파일을 보기 전에 읽은 마감 시각. 같은 마감인지 가리는 데만 쓰고 앞뒤를 비교하지 않는다(시계가 뒤로 갈 수 있다)
     */
    public void reopenIfChanged(long recordingId, String relativePath, FileLookup file, Instant closedAt) {
        locked(recordingId, recording -> segment(recording, relativePath)
                .ifPresent(segment -> reopen(recording, segment, file.sizeBytes(), file.modifiedAt(), closedAt)));
    }

    /**
     * 폴더와 구간이 모두 맞을 때만 수집을 끝낸다. 등록되지 않은 파일은 더하고, 바뀐 파일은 다시 열고, 없어진 파일이 있으면 끝내지 않는다.
     *
     * @param closings 폴더를 읽기 전에 읽은 마감 시각(상대 경로별)
     * @return 등록된 파일이 폴더에 없으면 false
     */
    public boolean finishIngest(long recordingId, FolderListing listing, Map<String, Instant> closings) {
        if (!listing.readable()) {
            return true;
        }
        return Boolean.TRUE.equals(transaction.execute(status -> {
            Recording recording = recordings.lockById(recordingId).orElseThrow();
            if (recording.getIngestFinishedAt() != null) {
                return true;
            }
            addMissing(recording, filesOf(listing));
            Map<String, ObservedFile> present = byPath(listing);
            boolean ready = true;
            boolean complete = true;
            List<RecordingSegment> segments = recordings.findSegments(recordingId);
            for (RecordingSegment segment : segments) {
                if (segment.getExcessDeletedAt() != null) {
                    continue;
                }
                ObservedFile observed = present.get(segment.getRelativePath());
                if (observed == null) {
                    complete = false;
                } else {
                    reopen(recording, segment, observed.sizeBytes(), observed.modifiedAt(),
                            closings.get(segment.getRelativePath()));
                    ready &= segment.matches(observed.sizeBytes(), observed.modifiedAt());
                }
            }
            if (complete) {
                recording.sourcesFound();
            }
            if (ready && complete && recording.finishIngest(clock.instant())) {
                logFinished(recording, segments);
            }
            return complete;
        }));
    }

    /** 지운 녹화의 수집을 끝낸다. 송출이 끝난 것을 확인한 뒤에만 부른다. 병합하지 않으므로 경계와 원본을 따지지 않는다. */
    public void finishDeleted(long recordingId) {
        locked(recordingId, recording -> recording.finishDeletedIngest(clock.instant()));
    }

    /** 원본이 없어 보류한 녹화의 원본이 모두 돌아왔으면 수집부터 다시 한다(RC-D060 (2)). */
    public void reopenReturned(long recordingId, FolderListing listing) {
        locked(recordingId, recording -> {
            Set<String> present = byPath(listing).keySet();
            if (listing.readable() && recording.isWaitingForSources() && recordings.findSegments(recordingId).stream()
                    .filter(segment -> recording.inclusionOf(segment) == Inclusion.INCLUDED)
                    .allMatch(segment -> present.contains(segment.getRelativePath()))) {
                recording.reopenIngest(true, clock.instant());
                log.info("없던 녹화 파일이 돌아와 다시 확인한다: broadcastId={}", recording.getBroadcastId());
            }
        });
    }

    /** 중지를 요청한 뒤 더 녹화된 시간과 용량을 함께 남긴다(RC-D031 (5)). */
    private static void logFinished(Recording recording, List<RecordingSegment> segments) {
        long duration = segments.stream().mapToLong(s -> s.getDurationMs() == null ? 0 : s.getDurationMs()).sum();
        long bytes = segments.stream().mapToLong(RecordingSegment::getSizeBytes).sum();
        log.info("녹화 수집 완료: broadcastId={}, segments={}, durationMs={}, bytes={}, overDurationMs={}, overBytes={}",
                recording.getBroadcastId(), segments.size(), duration, bytes,
                recording.isStopRequested() ? duration - recording.getStopRequestedDurationMs() : 0,
                recording.isStopRequested() ? bytes - recording.getStopRequestedBytes() : 0);
    }

    /**
     * 공개한 녹화의 원본인지. 크기와 수정 시각을 더 바꾸지 않는다. 바꾸면 로컬 정리가 검증 뒤에 바뀐 파일을 "기록과 같다"고 보고 지운다
     * (RC-D054 (2)).
     */
    private static boolean isFrozen(Recording recording, RecordingSegment segment) {
        return recording.hasBeenPublished() && !segment.isRegisteredAfterPublish();
    }

    private void reopen(Recording recording, RecordingSegment segment, long size, Instant modifiedAt, Instant closedAt) {
        if (!isFrozen(recording, segment) && segment.isClosed() && segment.getClosedAt().equals(closedAt)
                && segment.reopenIfChanged(size, modifiedAt)) {
            recordings.save(segment);
            reopenIngest(recording, segment);
            log.warn("마감 뒤 바뀐 녹화 파일을 다시 확인한다: broadcastId={}, segmentId={}", recording.getBroadcastId(),
                    segment.getId());
        }
    }

    /**
     * 등록되지 않은 파일만 더한다. 이미 있는 구간은 바꾸지 않으므로 중복 Hook이 중지 전후 판정을 바꾸지 않는다. 삭제되거나 만료된 녹화의 수집이
     * 끝났으면 더하지 않는다. 다시 처리할 일이 없고, 물리 정리는 폴더를 직접 보고 지운다.
     */
    private void addMissing(Recording recording, Collection<RecordingFile> files) {
        if (files.isEmpty() || ReplayEligibility.isRemovable(recording, clock.instant()) && !recording.isOpen()) {
            return;
        }
        Map<Long, String> known = recordings.findSegments(recording.getId()).stream()
                .collect(Collectors.toMap(RecordingSegment::getStartOrder, RecordingSegment::getRelativePath));
        for (RecordingFile file : files) {
            String path = known.putIfAbsent(file.startOrder(), file.relativePath());
            if (path == null) {
                RecordingSegment added = recordings.save(
                        RecordingSegment.open(recording.getId(), file, recording.isStopRequested(),
                                recording.hasBeenPublished()));
                if (reopenIngest(recording, added)) {
                    log.warn("수집을 끝낸 뒤 새 녹화 파일을 찾았다: broadcastId={}", recording.getBroadcastId());
                }
            } else if (!path.equals(file.relativePath())) {
                log.error("시작 시각이 같은 다른 녹화 파일이 있다: broadcastId={}, startOrder={}",
                        recording.getBroadcastId(), file.startOrder());
            }
        }
    }

    /** 후처리를 시작한 뒤에는 병합 대상만 결과를 바꾼다. 초과이거나 증명할 수 없는 파일은 넣지 않으므로 다시 열지 않는다. */
    private boolean reopenIngest(Recording recording, RecordingSegment segment) {
        if (ReplayEligibility.isRemovable(recording, clock.instant())) {
            return false;
        }
        if (recording.isPostprocessed() && recording.inclusionOf(segment) != Inclusion.INCLUDED) {
            log.warn("후처리를 시작한 뒤 병합하지 않을 녹화 파일을 찾았다: broadcastId={}, segmentId={}", recording.getBroadcastId(),
                    segment.getId());
            return false;
        }
        if (recording.hasBeenPublished()) {
            log.warn("공개한 뒤 늦은 녹화 파일을 찾아 남겨 둔다: broadcastId={}, segmentId={}", recording.getBroadcastId(),
                    segment.getId());
            return false;
        }
        return recording.reopenIngest(recording.inclusionOf(segment) == Inclusion.INCLUDED, clock.instant());
    }

    private static Boundary lastOf(List<RecordingSegment> segments) {
        return segments.stream().map(RecordingSegment::getStartOrder).max(Long::compare).map(Boundary::at)
                .orElseGet(Boundary::none);
    }

    private Optional<RecordingSegment> segment(Recording recording, String relativePath) {
        return recordings.findSegments(recording.getId()).stream()
                .filter(segment -> segment.getRelativePath().equals(relativePath)).findFirst();
    }

    private static List<RecordingFile> filesOf(FolderListing listing) {
        return listing.files().stream().map(ObservedFile::file).toList();
    }

    private void locked(long recordingId, Consumer<Recording> change) {
        transaction.executeWithoutResult(status -> change.accept(recordings.lockById(recordingId).orElseThrow()));
    }
}
