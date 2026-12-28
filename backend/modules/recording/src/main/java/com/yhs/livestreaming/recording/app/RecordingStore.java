package com.yhs.livestreaming.recording.app;

import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import com.yhs.livestreaming.recording.domain.Boundary;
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
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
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
        locked(recordingId, recording -> segment(recording, relativePath).ifPresent(segment -> {
            if (segment.close(evidence, reported, file.sizeBytes(), file.modifiedAt(), clock.instant())) {
                recordings.save(segment);
                recording.reopenIngest();
            }
        }));
    }

    /**
     * 중지 의도와 경계를 함께 저장한다(RC-D034). 폴더를 읽은 뒤 Hook이 먼저 등록한 구간도 포함하도록 잠근 뒤의 구간으로 경계를 정한다.
     *
     * <p>미지원 코덱은 어느 파일이 그 연결의 것인지 확인하기 전이라 미확정으로 저장하고 {@link #resolveCodecBoundary}가 정한다.
     */
    public void requestStop(long recordingId, StopReason reason, FolderListing listing, Usage usage) {
        locked(recordingId, recording -> {
            if (recording.isStopRequested()) {
                return;
            }
            addMissing(recording, filesOf(listing));
            Boundary boundary = listing.readable() && reason != StopReason.UNSUPPORTED_CODEC
                    ? lastOf(recording, segment -> true) : Boundary.undetermined();
            recording.requestStop(reason, boundary, usage.durationMs(), usage.bytes(), clock.instant());
            log.info("녹화 중지 결정: broadcastId={}, reason={}, boundary={}, durationMs={}, bytes={}",
                    recording.getBroadcastId(), reason, boundary.state(), usage.durationMs(), usage.bytes());
        });
    }

    /**
     * 미확정 경계를 다시 판정한다. 서로 다른 시계를 비교하지 않는다. 중지를 저장하기 전에 등록된 구간은 확실한 포함 대상이고, 그 밖의
     * 파일이 하나도 없을 때만 확정한다. 다른 파일이 있으면 이름의 시각이 더 일러도 언제 시작됐는지 증명할 수 없어 미확정으로 둔다. 중지 전에
     * 시작한 파일이 늦게 만들어질 수 있으므로 {@link RecordingDiskMonitor#LATE_FILE_WAIT}이 지난 뒤에 부른다.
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
            if (recordings.findSegments(recordingId).stream()
                    .allMatch(segment -> segment.getCreatedAt().isBefore(recording.getStopRequestedAt()))) {
                recording.resolveBoundary(lastOf(recording, segment -> true));
            }
        });
    }

    /**
     * 미지원 코덱으로 멈춘 녹화의 경계를 정한다(RC-D034 (5), RC-D035 (9)). 그 연결이 쓴 파일만 빼고, 나머지가 모두 그 앞에 있을 때만
     * 확정한다. 시계가 뒤로 가서 순서가 섞이면 경계 하나로 가를 수 없어 미확정으로 둔다.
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
            Boundary earlier = lastOf(recording, segment -> !segment.getRelativePath().equals(writtenPath));
            if (writerFits && (earlier.order() == null || earlier.order() < availableOrder)) {
                recording.resolveBoundary(earlier);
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
                .filter(segment -> recording.inclusionOf(segment.getStartOrder()) == Inclusion.EXCESS && segment.isClosed())
                .ifPresent(segment -> {
                    segment.markExcessDeleted(clock.instant());
                    recordings.save(segment);
                }));
    }

    /** 마감 뒤 바뀐 파일의 마감을 취소한다. 파일을 본 뒤에 새로 마감된 구간은 건드리지 않는다. */
    public void reopenIfChanged(long recordingId, String relativePath, FileLookup file, Instant observedAt) {
        locked(recordingId, recording -> segment(recording, relativePath)
                .ifPresent(segment -> reopen(recording, segment, file.sizeBytes(), file.modifiedAt(), observedAt)));
    }

    /**
     * 폴더와 구간이 모두 맞을 때만 수집을 끝낸다. 등록되지 않은 파일은 더하고, 바뀐 파일은 다시 열고, 없어진 파일이 있으면 끝내지 않는다.
     *
     * @param observedAt 폴더를 읽기 직전 시각
     * @return 등록된 파일이 폴더에 없으면 false
     */
    public boolean finishIngest(long recordingId, FolderListing listing, Instant observedAt) {
        if (!listing.readable()) {
            return true;
        }
        return Boolean.TRUE.equals(transaction.execute(status -> {
            Recording recording = recordings.lockById(recordingId).orElseThrow();
            if (recording.getIngestFinishedAt() != null) {
                return true;
            }
            addMissing(recording, filesOf(listing));
            Map<String, ObservedFile> present = listing.files().stream()
                    .collect(Collectors.toMap(observed -> observed.file().relativePath(), Function.identity()));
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
                    reopen(recording, segment, observed.sizeBytes(), observed.modifiedAt(), observedAt);
                    ready &= segment.matches(observed.sizeBytes(), observed.modifiedAt());
                }
            }
            if (ready && complete && recording.finishIngest(clock.instant())) {
                logFinished(recording, segments);
            }
            return complete;
        }));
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

    private void reopen(Recording recording, RecordingSegment segment, long size, Instant modifiedAt, Instant observedAt) {
        if (segment.isClosed() && segment.getClosedAt().isBefore(observedAt) && segment.reopenIfChanged(size, modifiedAt)) {
            recordings.save(segment);
            recording.reopenIngest();
            log.warn("마감 뒤 바뀐 녹화 파일을 다시 확인한다: broadcastId={}, segmentId={}", recording.getBroadcastId(),
                    segment.getId());
        }
    }

    private void addMissing(Recording recording, Collection<RecordingFile> files) {
        if (files.isEmpty()) {
            return;
        }
        Map<Long, String> known = recordings.findSegments(recording.getId()).stream()
                .collect(Collectors.toMap(RecordingSegment::getStartOrder, RecordingSegment::getRelativePath));
        for (RecordingFile file : files) {
            String path = known.putIfAbsent(file.startOrder(), file.relativePath());
            if (path == null) {
                recordings.save(RecordingSegment.open(recording.getId(), file));
                if (recording.reopenIngest()) {
                    log.warn("수집을 끝낸 뒤 새 녹화 파일을 찾았다: broadcastId={}", recording.getBroadcastId());
                }
            } else if (!path.equals(file.relativePath())) {
                log.error("시작 시각이 같은 다른 녹화 파일이 있다: broadcastId={}, startOrder={}",
                        recording.getBroadcastId(), file.startOrder());
            }
        }
    }

    private Boundary lastOf(Recording recording, Predicate<RecordingSegment> included) {
        return recordings.findSegments(recording.getId()).stream().filter(included)
                .map(RecordingSegment::getStartOrder).max(Long::compare).map(Boundary::at).orElseGet(Boundary::none);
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
