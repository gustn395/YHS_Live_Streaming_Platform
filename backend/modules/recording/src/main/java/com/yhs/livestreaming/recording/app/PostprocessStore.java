package com.yhs.livestreaming.recording.app;

import com.yhs.livestreaming.recording.domain.Inclusion;
import com.yhs.livestreaming.recording.domain.LateLoss;
import com.yhs.livestreaming.recording.domain.ProcessStage;
import com.yhs.livestreaming.recording.domain.Recording;
import com.yhs.livestreaming.recording.domain.RecordingSegment;
import com.yhs.livestreaming.recording.domain.RecordingStatus;
import com.yhs.livestreaming.recording.domain.ScannedFile;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 후처리의 선점과 확정(RC-D043·RC-D045). 모두 녹화 행을 잠그는 짧은 트랜잭션이고, 파일과 외부 프로그램은 다루지 않는다.
 */
@Component
public class PostprocessStore {

    /** 확정 호출이 예외로 끝나 커밋됐는지 모를 때 확인한 사실. */
    public enum Settlement {
        /** 이 작업의 결과가 커밋됐다. 결과 파일을 지우면 안 된다. */
        CONFIRMED,
        /** 커밋되지 않았고 작업은 아직 이 작업의 것이다. 같은 결과로 다시 확정할 수 있다. */
        PENDING,
        /** 다른 작업으로 넘어갔거나 입력이 바뀌었다. 이 작업의 결과는 아무도 쓰지 않는다. */
        LOST
    }

    private final RecordingRepository recordings;
    private final PostprocessRepository results;
    private final TransactionTemplate transaction;
    private final Clock clock;

    public PostprocessStore(RecordingRepository recordings, PostprocessRepository results,
                            PlatformTransactionManager transactions, Clock clock) {
        this.recordings = recordings;
        this.results = results;
        this.transaction = new TransactionTemplate(transactions);
        this.clock = clock;
    }

    public List<PostprocessRepository.Candidate> findProcessable() {
        return results.findProcessable(clock.instant());
    }

    /**
     * 처리 중으로 남은 작업을 실패로 거둔다(RC-D059). 후처리를 하는 스레드가 처리 중인 것이 없을 때만 부른다. 그래서 시간으로 추정하지 않아도
     * 남은 작업에는 모두 주인이 없다.
     */
    public int recoverInterrupted() {
        int recovered = 0;
        for (long recordingId : results.findProcessing()) {
            recovered += Boolean.TRUE.equals(transaction.execute(status -> {
                Recording recording = recordings.lockById(recordingId).orElseThrow();
                return recording.recoverInterrupted(recording.getProcessToken(), clock.instant());
            })) ? 1 : 0;
        }
        return recovered;
    }

    /** 병합할 파일의 크기 합. 공간을 확인할 때 쓰는 어림값이고 잠그지 않는다. */
    public long inputBytes(long recordingId) {
        return Optional.ofNullable(transaction.execute(status -> includedOf(recordings.findById(recordingId)
                .orElseThrow()).stream().mapToLong(RecordingSegment::getSizeBytes).sum())).orElseThrow();
    }

    /** 그 폴더의 녹화에서 병합할 파일의 크기 합. 녹화가 없거나 크기를 모르면 0이다. */
    public long inputBytesOf(String streamPathId) {
        return Optional.ofNullable(transaction.execute(status -> recordings.findByStreamPathId(streamPathId).stream()
                .flatMap(recording -> includedOf(recording).stream()).filter(RecordingSegment::isClosed)
                .mapToLong(RecordingSegment::getSizeBytes).sum())).orElseThrow();
    }

    /**
     * 결과 파일을 아무도 쓰지 않는지(RC-D063 (2)). 후처리하는 스레드가 처리 중인 것이 없을 때 묻는다. 녹화가 없으면 DB를 잘못 연결했을 수 있어
     * 쓰지 않는다고 하지 않는다.
     */
    public boolean isUnusedResult(String streamPathId, String relativePath) {
        return Boolean.TRUE.equals(transaction.execute(status -> {
            Optional<Recording> recording = recordings.findByStreamPathId(streamPathId);
            return recording.isPresent() && recording.get().getStatus() != RecordingStatus.PROCESSING
                    && !results.isResultFile(relativePath);
        }));
    }

    /** 동시에 불러도 하나만 받는다. 그 사이 조건이 달라졌으면 비어 있다. */
    public Optional<ProcessJob> claim(long recordingId) {
        return transaction.execute(status -> {
            Recording recording = recordings.lockById(recordingId).orElseThrow();
            List<RecordingSegment> segments = includedOf(recording);
            String token = UUID.randomUUID().toString();
            if (segments.isEmpty() || !recording.startProcessing(token, clock.instant())) {
                return Optional.<ProcessJob>empty();
            }
            return Optional.of(new ProcessJob(recordingId, recording.getBroadcastId(), recording.getStreamPathId(),
                    token, segments, recording.getStopRequestedAt(), recording.getStopAppliedAt()));
        });
    }

    /**
     * 결과를 확정한다. 선점할 때의 입력이 그대로일 때만 저장한다.
     *
     * @return 작업을 잃었거나 입력이 달라졌으면 false. 이때 결과는 쓸 수 없다
     */
    public boolean confirm(ProcessJob job, ProcessOutcome outcome) {
        return change(job, recording -> {
            if (!recording.isProcessedBy(job.token())) {
                return false;
            }
            if (!sameInput(job.segments(), includedOf(recording))) {
                recording.releaseProcessing(job.token());
                return false;
            }
            results.replaceResult(job.recordingId(), outcome);
            return outcome.holdReason() == null ? recording.completeProcessing(job.token())
                    : recording.withhold(job.token(), outcome.holdReason());
        });
    }

    public boolean fail(ProcessJob job, ProcessStage stage, long elapsedMs) {
        return change(job, recording -> recording.failProcessing(job.token(), stage, elapsedMs, clock.instant()));
    }

    /** 결과 없이 놓는다. 공간 부족이나 취소처럼 실패로 세지 않는 경우다. */
    public boolean release(ProcessJob job) {
        return change(job, recording -> recording.releaseProcessing(job.token()));
    }

    /** 원본이 없거나 달라 수집부터 다시 확인하게 한다. */
    public boolean awaitSources(ProcessJob job) {
        return change(job, recording -> recording.awaitSources(job.token()));
    }

    public List<LateFile> findLateFiles() {
        return results.findLateFiles();
    }

    /**
     * 공개한 뒤 늦게 온 파일의 판정을 남긴다(RC-D062). 유실이 기준을 넘은 것이 확인되면 공개를 내린다. 결과와 객체, 파일은 그대로 둔다.
     *
     * @param scan 검사하지 못했거나 손상돼 아무것도 확인할 수 없으면 비어 있다. 그러면 공개를 유지한다
     * @return 공개를 내렸는지
     */
    public boolean judgeLate(LateFile late, Optional<ScannedFile> scan) {
        return Boolean.TRUE.equals(transaction.execute(status -> {
            Recording recording = recordings.lockById(late.recordingId()).orElseThrow();
            Optional<RecordingSegment> segment = recordings.findSegments(recording.getId()).stream()
                    .filter(now -> now.getId().equals(late.segment().getId()) && now.getLateCheckedAt() == null
                            && now.matches(late.segment().getSizeBytes(), late.segment().getModifiedAt())).findFirst();
            if (!recording.isPublished() || segment.isEmpty()) {
                return false;
            }
            segment.get().markLateChecked(clock.instant());
            recordings.save(segment.get());
            if (scan.isEmpty()) {
                return false;
            }
            LateLoss loss = LateLoss.of(recording.getId(), results.findTimeline(recording.getId()),
                    results.findGaps(recording.getId()), scan.get());
            results.addGaps(loss.found());
            return loss.exceeds() && recording.withdraw(recording.getProcessToken(), clock.instant());
        }));
    }

    /** 행을 잠가 진행 중인 확정이 끝나기를 기다린 뒤 판정한다. */
    public Settlement settle(ProcessJob job) {
        return transaction.execute(status -> {
            Recording recording = recordings.lockById(job.recordingId()).orElseThrow();
            if (recording.isProcessedBy(job.token())) {
                return Settlement.PENDING;
            }
            return recording.isPostprocessed() && job.token().equals(recording.getProcessToken())
                    ? Settlement.CONFIRMED : Settlement.LOST;
        });
    }

    private boolean change(ProcessJob job, Predicate<Recording> change) {
        return Boolean.TRUE.equals(transaction.execute(
                status -> change.test(recordings.lockById(job.recordingId()).orElseThrow())));
    }

    private List<RecordingSegment> includedOf(Recording recording) {
        return recordings.findSegments(recording.getId()).stream()
                .filter(segment -> recording.inclusionOf(segment) == Inclusion.INCLUDED).toList();
    }

    private static boolean sameInput(List<RecordingSegment> before, List<RecordingSegment> now) {
        if (before.size() != now.size()) {
            return false;
        }
        for (int i = 0; i < before.size(); i++) {
            RecordingSegment segment = before.get(i);
            if (!segment.getId().equals(now.get(i).getId())
                    || !now.get(i).matches(segment.getSizeBytes(), segment.getModifiedAt())) {
                return false;
            }
        }
        return true;
    }
}
