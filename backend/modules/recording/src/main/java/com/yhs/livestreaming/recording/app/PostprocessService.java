package com.yhs.livestreaming.recording.app;

import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.recording.app.PostprocessException.Reason;
import com.yhs.livestreaming.recording.app.PostprocessMedia.Merged;
import com.yhs.livestreaming.recording.app.PostprocessMedia.Work;
import com.yhs.livestreaming.recording.app.PostprocessRepository.Candidate;
import com.yhs.livestreaming.recording.app.PostprocessStore.Settlement;
import com.yhs.livestreaming.recording.domain.MergeSpace;
import com.yhs.livestreaming.recording.domain.Overrun;
import com.yhs.livestreaming.recording.domain.ProcessStage;
import com.yhs.livestreaming.recording.domain.RecordingJudge;
import com.yhs.livestreaming.recording.domain.RecordingJudge.Judgement;
import com.yhs.livestreaming.recording.domain.RecordingResult;
import com.yhs.livestreaming.recording.domain.RecordingResult.Measures;
import com.yhs.livestreaming.recording.domain.RecordingResult.ResultFile;
import com.yhs.livestreaming.recording.domain.RecordingSegment;
import com.yhs.livestreaming.recording.domain.ScannedFile;
import com.yhs.livestreaming.recording.domain.SpaceWait;
import com.yhs.livestreaming.recording.domain.TimelineEntry;
import com.yhs.livestreaming.recording.domain.Timelines;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongConsumer;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * 수집이 끝난 녹화를 하나씩 검사·병합·검증해 확정한다(RC-W05). 선점과 확정만 짧은 트랜잭션이고, 파일과 FFmpeg를 다루는 동안에는 트랜잭션도
 * 행 잠금도 없다. 한 스레드에서만 부른다.
 *
 * <p>공간을 기다리는 녹화는 메모리에만 적는다. 재시작하면 바로 다시 확인하며, 병합 중에도 1초마다 공간을 보므로 안전하다.
 */
@Service
public class PostprocessService {

    private static final Logger log = LoggerFactory.getLogger(PostprocessService.class);
    private static final Duration LIMIT = Duration.ofMinutes(30);
    private static final int CONFIRM_ATTEMPTS = 3;
    private static final long CONFIRM_WAIT_MILLIS = 1_000;

    private final PostprocessStore store;
    private final PublishObservationStore observations;
    private final PostprocessMedia media;
    private final RecordingFiles files;
    private final RecordingActivity activity;
    private final BroadcastQueryApi broadcasts;
    private final RecordingProperties properties;
    private final LongSupplier nanos;
    private final LongConsumer sleep;
    private final Map<Long, SpaceWait> waiting = new HashMap<>();
    private volatile boolean stopping;

    @Autowired
    public PostprocessService(PostprocessStore store, PublishObservationStore observations, PostprocessMedia media,
                              RecordingFiles files, RecordingActivity activity, BroadcastQueryApi broadcasts,
                              RecordingProperties properties) {
        this(store, observations, media, files, activity, broadcasts, properties, System::nanoTime,
                PostprocessService::pause);
    }

    PostprocessService(PostprocessStore store, PublishObservationStore observations, PostprocessMedia media,
                       RecordingFiles files, RecordingActivity activity, BroadcastQueryApi broadcasts,
                       RecordingProperties properties, LongSupplier nanos, LongConsumer sleep) {
        this.store = store;
        this.observations = observations;
        this.media = media;
        this.files = files;
        this.activity = activity;
        this.broadcasts = broadcasts;
        this.properties = properties;
        this.nanos = nanos;
        this.sleep = sleep;
    }

    /** 처리할 수 있는 녹화를 오래된 것부터 모두 처리한다. */
    public void tick() {
        if (stopping || !media.isReady()) {
            return;
        }
        List<Candidate> candidates = store.findProcessable();
        waiting.keySet().retainAll(candidates.stream().map(Candidate::recordingId).collect(Collectors.toSet()));
        for (Candidate candidate : candidates) {
            if (stopping || !media.isReady()) {
                return;
            }
            try {
                if (broadcasts.findStatus(candidate.broadcastId()).isPresent() && hasSpace(candidate.recordingId())) {
                    store.claim(candidate.recordingId()).ifPresent(this::process);
                }
            } catch (RuntimeException ex) {
                log.error("후처리를 시작하지 못했다: recordingId={}, type={}", candidate.recordingId(),
                        ex.getClass().getName());
            }
        }
    }

    /** 진행 중인 작업을 멈추고 새로 시작하지 않는다. 멈춘 녹화는 다음 기동 때 처음부터 다시 처리한다. */
    public void stop() {
        stopping = true;
    }

    private boolean hasSpace(long recordingId) {
        boolean enough = MergeSpace.canStart(files.usableBytes(), store.inputBytes(recordingId), activity.isIdle());
        SpaceWait wait = waiting.get(recordingId);
        if (wait == null) {
            if (!enough) {
                waitForSpace(recordingId);
            }
            return enough;
        }
        if (!wait.check(enough, nanos.getAsLong())) {
            return false;
        }
        waiting.remove(recordingId);
        return true;
    }

    private void waitForSpace(long recordingId) {
        waiting.put(recordingId, new SpaceWait(nanos.getAsLong()));
        log.warn("병합할 공간이 부족해 기다린다: recordingId={}", recordingId);
    }

    private void process(ProcessJob job) {
        Budget budget = new Budget(LIMIT, nanos, () -> stopping);
        Attempt attempt = new Attempt(job, budget);
        ProcessOutcome outcome;
        try {
            outcome = attempt.run();
        } catch (PostprocessException ex) {
            abandon(attempt, ex.getReason(), ex);
            return;
        } catch (RuntimeException ex) {
            abandon(attempt, Reason.FAILED, ex);
            return;
        }
        if (confirm(attempt, outcome)) {
            log.info("녹화 후처리를 마쳤다: recordingId={}, hold={}, elapsedMs={}, over={}", job.recordingId(),
                    outcome.holdReason(), budget.elapsedMs(), outcome.result().getMeasures().overrun().cause());
        }
    }

    private void abandon(Attempt attempt, Reason reason, Exception cause) {
        ProcessJob job = attempt.job;
        try {
            switch (reason) {
                case NO_SPACE -> {
                    store.release(job);
                    waitForSpace(job.recordingId());
                }
                case UNAVAILABLE, CANCELLED -> store.release(job);
                case FAILED, TIMED_OUT -> {
                    long elapsed = attempt.budget.elapsedMs();
                    log.error("녹화 후처리 실패: recordingId={}, stage={}, reason={}, elapsedMs={}, message={}, cause={}",
                            job.recordingId(), attempt.stage, reason, elapsed, cause.getMessage(),
                            (cause.getCause() == null ? cause : cause.getCause()).getClass().getName());
                    store.fail(job, attempt.stage, elapsed);
                }
            }
        } catch (RuntimeException ex) {
            // 녹화는 PROCESSING으로 남는다. 고착된 작업의 회수는 RC-BE-06이 맡는다
            log.error("후처리 상태를 되돌리지 못했다: recordingId={}, type={}", job.recordingId(),
                    ex.getClass().getName());
        }
    }

    /**
     * 확정한다. 커밋됐는지 모르면 먼저 확인하고, 아무도 쓰지 않는 것이 확실할 때만 결과 파일을 지운다.
     *
     * @return 이 결과가 확정됐는지
     */
    private boolean confirm(Attempt attempt, ProcessOutcome outcome) {
        ProcessJob job = attempt.job;
        Settlement settlement = null;
        for (int tries = 1; tries <= CONFIRM_ATTEMPTS; tries++) {
            try {
                if (store.confirm(job, outcome)) {
                    return true;
                }
                log.info("처리하는 동안 입력이 바뀌어 결과를 버린다: recordingId={}", job.recordingId());
                media.deleteResult(job);
                return false;
            } catch (RuntimeException ex) {
                log.warn("후처리 확정이 불확실하다: recordingId={}, attempt={}, type={}", job.recordingId(), tries,
                        ex.getClass().getName());
            }
            settlement = settle(job);
            if (settlement == Settlement.CONFIRMED) {
                return true;
            }
            if (settlement == Settlement.LOST) {
                media.deleteResult(job);
                return false;
            }
            sleep.accept(CONFIRM_WAIT_MILLIS);
        }
        // 커밋되지 않은 것을 확인했고 작업도 아직 우리 것일 때만 실패로 남기고 결과를 지운다
        if (settlement == Settlement.PENDING && failConfirm(attempt)) {
            media.deleteResult(job);
            return false;
        }
        log.error("후처리를 확정하지 못했다. 결과 파일은 남긴다: recordingId={}", job.recordingId());
        return false;
    }

    private boolean failConfirm(Attempt attempt) {
        try {
            return store.fail(attempt.job, ProcessStage.CONFIRM, attempt.budget.elapsedMs());
        } catch (RuntimeException ex) {
            log.warn("후처리 실패를 기록하지 못했다: recordingId={}, type={}", attempt.job.recordingId(),
                    ex.getClass().getName());
            return false;
        }
    }

    /** @return DB에 닿지 못해 알 수 없으면 null */
    private Settlement settle(ProcessJob job) {
        try {
            return store.settle(job);
        } catch (RuntimeException ex) {
            log.warn("후처리 확정 여부를 확인하지 못했다: recordingId={}, type={}", job.recordingId(),
                    ex.getClass().getName());
            return null;
        }
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    /** 녹화 하나의 처리. 실패했을 때 어느 단계였는지 안다. */
    private final class Attempt {

        private final ProcessJob job;
        private final Budget budget;
        private ProcessStage stage = ProcessStage.INSPECT;

        private Attempt(ProcessJob job, Budget budget) {
            this.job = job;
            this.budget = budget;
        }

        private ProcessOutcome run() throws PostprocessException {
            requireUnchanged();
            try (Work work = media.open(job, budget)) {
                List<ScannedFile> scanned = new ArrayList<>();
                for (RecordingSegment segment : job.segments()) {
                    scanned.add(new ScannedFile(segment.getId(), startOf(segment), segment.getModifiedAt(),
                            segment.getSizeBytes(), work.inspect(segment)));
                }
                Judgement judgement = RecordingJudge.judge(job.recordingId(), scanned,
                        observations.findByRecording(job.recordingId()), job.stopRequestedAt());
                RecordingResult result = RecordingResult.of(job.recordingId(), job.token(),
                        measure(scanned, judgement));
                if (judgement.hold() != null) {
                    return ProcessOutcome.withheld(judgement.hold(), result, judgement.gaps());
                }

                stage = ProcessStage.MERGE;
                requireUnchanged();
                long inputBytes = judgement.merged().stream().mapToLong(ScannedFile::sizeBytes).sum();
                // 입력을 검사하는 동안 여유가 줄었을 수 있다
                if (!MergeSpace.canStart(files.usableBytes(), inputBytes, activity.isIdle())) {
                    throw new PostprocessException(Reason.NO_SPACE, "병합을 시작할 공간이 없다");
                }
                MergeSpace space = new MergeSpace(inputBytes);
                work.merge(judgement.merged().stream().map(ScannedFile::segmentId).toList(),
                        written -> space.mustStop(files.usableBytes(), written, activity.isIdle()));

                stage = ProcessStage.VERIFY;
                Merged merged = work.verify();
                List<TimelineEntry> timeline = Timelines.of(job.recordingId(), judgement.merged(), merged.offsets(),
                        merged.durationMs());
                requireUnchanged();
                String path = work.publish(); // 이 뒤에는 실패할 일이 없어야 한다. 확정하지 않은 완성본이 남는다
                stage = ProcessStage.CONFIRM;
                return ProcessOutcome.processed(result.withFile(new ResultFile(path, merged.sizeBytes(),
                        merged.durationMs(), merged.sha256(), merged.modifiedAt())), timeline, judgement.gaps());
            }
        }

        /** 구간에 저장한 시작 시각은 ms까지다. 순서 값이 파일 이름 그대로의 마이크로초다. */
        private Instant startOf(RecordingSegment segment) {
            return Instant.EPOCH.plus(segment.getStartOrder(), ChronoUnit.MICROS);
        }

        private Measures measure(List<ScannedFile> scanned, Judgement judgement) {
            return new Measures(
                    scanned.stream().mapToLong(file -> file.scan().endMicros()).sum() / 1_000,
                    scanned.stream().mapToLong(ScannedFile::sizeBytes).sum(),
                    scanned.stream().anyMatch(file -> !file.scan().audio().isEmpty()),
                    judgement.audioObserved(), judgement.videoIntervalMs(), judgement.shortAudioLossMs(),
                    Overrun.of(scanned, properties.maxDuration(), properties.maxBytes(),
                            new Overrun.Stop(job.stopRequestedAt(), job.stopAppliedAt())));
        }

        /** 수집이 끝난 뒤에는 주기 검사가 파일을 보지 않으므로 쓰기 전과 쓴 뒤에 직접 확인한다. */
        private void requireUnchanged() throws PostprocessException {
            for (RecordingSegment segment : job.segments()) {
                FileLookup file = files.find(segment.getRelativePath());
                if (!file.isFound() || !segment.matches(file.sizeBytes(), file.modifiedAt())) {
                    throw new PostprocessException(Reason.FAILED, "녹화 파일이 수집할 때와 다르다: " + file.status());
                }
            }
        }
    }
}
