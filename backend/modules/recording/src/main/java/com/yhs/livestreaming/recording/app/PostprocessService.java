package com.yhs.livestreaming.recording.app;

import com.yhs.livestreaming.recording.app.PostprocessException.Reason;
import com.yhs.livestreaming.recording.app.PostprocessMedia.Leftovers;
import com.yhs.livestreaming.recording.app.PostprocessMedia.Merged;
import com.yhs.livestreaming.recording.app.PostprocessMedia.UnprovenMerge;
import com.yhs.livestreaming.recording.app.PostprocessMedia.Work;
import com.yhs.livestreaming.recording.app.PostprocessRepository.Candidate;
import com.yhs.livestreaming.recording.app.PostprocessStore.Settlement;
import com.yhs.livestreaming.recording.domain.FileScan;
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
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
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
 * <p>한 스레드에서만 처리하므로 회차를 시작할 때 처리 중으로 남은 작업에는 주인이 없다. 그것을 먼저 거두고, 실패한 것은 정한 때에 다시 한다(RC-D059).
 *
 * <p>공간을 기다리는 녹화는 메모리에만 적는다. 재시작하면 바로 다시 확인하며, 병합 중에도 1초마다 공간을 보므로 안전하다.
 */
@Service
public class PostprocessService {

    private static final Logger log = LoggerFactory.getLogger(PostprocessService.class);
    private static final Duration LIMIT = Duration.ofMinutes(30);
    /** 녹화 폴더를 읽지 못했을 때 다시 하기까지의 시간. */
    private static final Duration UNREADABLE_WAIT = Duration.ofMinutes(10);
    /** 이전 병합이 끝났는지 모를 때 새 작업을 미루는 최대 시간(RC-D065 (3)). */
    private static final Duration LEFTOVER_WAIT = Duration.ofMinutes(10);
    /** 남은 파일을 찾는 간격. 끝나지 않은 것이 있으면 회차마다 본다. */
    private static final Duration LEFTOVER_INTERVAL = Duration.ofMinutes(10);
    private static final int CONFIRM_ATTEMPTS = 3;
    private static final long CONFIRM_WAIT_MILLIS = 1_000;

    private final PostprocessStore store;
    private final PublishObservationStore observations;
    private final PostprocessMedia media;
    private final RecordingFiles files;
    private final RecordingActivity activity;
    private final ReplayEligibility eligibility;
    private final RecordingProperties properties;
    private final LongSupplier nanos;
    private final LongConsumer sleep;
    private final Map<Long, SpaceWait> waiting = new HashMap<>();
    /** 녹화 폴더를 읽지 못해 미룬 녹화와 다시 할 때. */
    private final Map<Long, Long> unreadableUntil = new HashMap<>();
    /** 판정하지 못한 늦은 파일(구간 ID)을 다시 볼 때. */
    private final Map<Long, Long> lateAfter = new HashMap<>();
    private Long firstRound;
    private Long leftoversAt;
    private Leftovers leftovers;
    /** 종료를 확인하지 못한 병합이 더 쓸 수 있는 양의 합. */
    private long reserved;
    private volatile boolean stopping;

    @Autowired
    public PostprocessService(PostprocessStore store, PublishObservationStore observations, PostprocessMedia media,
                              RecordingFiles files, RecordingActivity activity, ReplayEligibility eligibility,
                              RecordingProperties properties) {
        this(store, observations, media, files, activity, eligibility, properties, System::nanoTime,
                PostprocessService::pause);
    }

    PostprocessService(PostprocessStore store, PublishObservationStore observations, PostprocessMedia media,
                       RecordingFiles files, RecordingActivity activity, ReplayEligibility eligibility,
                       RecordingProperties properties, LongSupplier nanos, LongConsumer sleep) {
        this.store = store;
        this.observations = observations;
        this.media = media;
        this.files = files;
        this.activity = activity;
        this.eligibility = eligibility;
        this.properties = properties;
        this.nanos = nanos;
        this.sleep = sleep;
    }

    /** 처리할 수 있는 녹화를 모두 처리한다. 하나에 몇 분이 걸릴 수 있어 매번 대상을 다시 읽는다. */
    public void tick() {
        if (stopping) {
            return;
        }
        int interrupted = store.recoverInterrupted();
        if (interrupted > 0) {
            log.warn("끝나지 않은 후처리 작업을 거뒀다: count={}", interrupted);
        }
        if (!checkLeftovers()) {
            return;
        }
        Set<Long> tried = new HashSet<>();
        while (!stopping && media.isReady()) {
            List<Candidate> candidates = store.findProcessable();
            Set<Long> ids = candidates.stream().map(Candidate::recordingId).collect(Collectors.toSet());
            waiting.keySet().retainAll(ids);
            unreadableUntil.keySet().retainAll(ids);
            Optional<Candidate> next = candidates.stream().filter(found -> !tried.contains(found.recordingId()))
                    .findFirst();
            if (next.isEmpty()) {
                checkLateFiles();
                return;
            }
            tried.add(next.get().recordingId());
            start(next.get());
            if (leftovers == null && !checkLeftovers()) {
                return;
            }
        }
    }

    // ---- 공개 뒤 늦은 파일(RC-D062) ----

    /** 기다리는 병합이 없을 때만 본다. */
    private void checkLateFiles() {
        List<LateFile> late = store.findLateFiles();
        lateAfter.keySet().retainAll(late.stream().map(file -> file.segment().getId()).collect(Collectors.toSet()));
        for (LateFile file : late) {
            Long after = lateAfter.get(file.segment().getId());
            if (stopping || !media.isReady()) {
                return;
            }
            if (after != null && nanos.getAsLong() - after < 0) {
                continue;
            }
            try {
                checkLate(file);
            } catch (RuntimeException ex) {
                log.warn("늦은 녹화 파일을 판정하지 못했다(다시 한다): recordingId={}, type={}", file.recordingId(),
                        ex.getClass().getName());
                lateAfter.put(file.segment().getId(), nanos.getAsLong() + UNREADABLE_WAIT.toNanos());
            }
        }
    }

    private void checkLate(LateFile late) {
        RecordingSegment segment = late.segment();
        // 임시 파일이 다른 작업의 것과 섞이지 않게 이 검사만의 토큰을 쓴다
        ProcessJob job = new ProcessJob(late.recordingId(), late.broadcastId(), late.streamPathId(),
                UUID.randomUUID().toString(), List.of(segment), null, null);
        Attempt attempt = new Attempt(job, new Budget(LIMIT, nanos, () -> stopping));
        Optional<ScannedFile> scan;
        try {
            attempt.requireUnchanged();
            try (Work work = media.open(job, attempt.budget)) {
                scan = Optional.of(attempt.inspect(work, segment))
                        .filter(file -> file.scan().damage() != FileScan.Damage.BROKEN);
            }
            attempt.requireUnchanged();
        } catch (PostprocessException ex) {
            if (ex.getReason() != Reason.FAILED && ex.getReason() != Reason.TIMED_OUT) {
                lateAfter.put(segment.getId(), nanos.getAsLong() + UNREADABLE_WAIT.toNanos());
                return;
            }
            log.warn("늦은 녹화 파일을 검사하지 못했다: recordingId={}, segmentId={}, reason={}, message={}", late.recordingId(),
                    segment.getId(), ex.getReason(), ex.getMessage());
            scan = Optional.empty();
        }
        if (store.judgeLate(late, scan)) {
            log.warn("늦은 녹화 파일로 유실이 확인돼 공개를 보류로 바꿨다: recordingId={}, segmentId={}", late.recordingId(),
                    segment.getId());
        } else {
            log.info("늦은 녹화 파일을 확인했고 공개를 유지한다: recordingId={}, segmentId={}, inspected={}", late.recordingId(),
                    segment.getId(), scan.isPresent());
        }
    }

    /**
     * 이전 실행이 남긴 것을 정리한다. 아직 쓰고 있을 수 있는 병합이 있으면 재시작 뒤 10분까지만 새 작업을 미루고, 그 뒤에는 더 쓸 수 있는 양을
     * 여유에서 뺀다. 미루는 시간이 지났다고 디스크 조건을 줄이지 않는다.
     *
     * @return 새 작업을 시작해도 되는지
     */
    private boolean checkLeftovers() {
        long now = nanos.getAsLong();
        firstRound = firstRound == null ? now : firstRound;
        if (leftovers == null || leftovers.pending() || !leftovers.unproven().isEmpty()
                || now - leftoversAt >= LEFTOVER_INTERVAL.toNanos()) {
            Leftovers before = leftovers;
            leftovers = media.findLeftovers().orElse(null);
            leftoversAt = now;
            if (leftovers == null) {
                return false;
            }
            if (!leftovers.unproven().isEmpty() && (before == null || !before.unproven().equals(leftovers.unproven()))) {
                log.warn("이전 병합이 끝났는지 확인하지 못했다. 임시 파일을 남기고 더 쓸 양을 여유에서 뺀다: {}", leftovers.unproven());
            }
            leftovers.results().forEach(this::deleteIfUnused);
        }
        reserved = leftovers.unproven().stream().mapToLong(this::remainingOf).sum();
        return leftovers.unproven().isEmpty() || now - firstRound >= LEFTOVER_WAIT.toNanos();
    }

    private long remainingOf(UnprovenMerge merge) {
        Long expected = merge.expectedBytes();
        if (expected == null && merge.streamPathId() != null) {
            long input = store.inputBytesOf(merge.streamPathId());
            expected = input == 0 ? null : MergeSpace.expectedOf(input);
        }
        return MergeSpace.remainingOf(expected, merge.writtenBytes());
    }

    /** 확정하지 못했거나 다시 처리해 바뀐 결과(RC-D063 (2)). 경로는 {@code processed/<경로 식별자>/<토큰>.mp4}다. */
    private void deleteIfUnused(String relativePath) {
        try {
            FileLookup file = files.find(relativePath);
            if (file.isFound() && store.isUnusedResult(relativePath.split("/")[1], relativePath)) {
                log.info("쓰지 않는 병합 결과를 지운다: path={}, bytes={}, result={}", relativePath, file.sizeBytes(),
                        files.delete(relativePath, file.sizeBytes(), file.modifiedAt()));
            }
        } catch (RuntimeException ex) {
            log.warn("쓰지 않는 병합 결과인지 확인하지 못해 남긴다: type={}", ex.getClass().getName());
        }
    }

    private void start(Candidate candidate) {
        long id = candidate.recordingId();
        try {
            Long until = unreadableUntil.get(id);
            if ((until == null || nanos.getAsLong() - until >= 0)
                    && eligibility.isPublishable(candidate.broadcastId(), candidate.ownerId()) && hasSpace(id)) {
                unreadableUntil.remove(id);
                store.claim(id).ifPresent(this::process);
            }
        } catch (RuntimeException ex) {
            log.error("후처리를 시작하지 못했다: recordingId={}, type={}", id, ex.getClass().getName());
        }
    }

    /** 진행 중인 작업을 멈추고 새로 시작하지 않는다. 멈춘 녹화는 다음 기동 때 처음부터 다시 처리한다. */
    public void stop() {
        stopping = true;
    }

    private boolean hasSpace(long recordingId) {
        boolean enough = MergeSpace.canStart(files.usableBytes(), store.inputBytes(recordingId), activity.isIdle(),
                reserved);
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
        leftovers = null; // 끄지 못한 병합이 있을 수 있다. 다음 녹화를 고르기 전에 다시 찾는다
        try {
            switch (reason) {
                case NO_SPACE -> {
                    store.release(job);
                    waitForSpace(job.recordingId());
                }
                case UNAVAILABLE, CANCELLED -> store.release(job);
                case UNREADABLE -> {
                    store.release(job);
                    unreadableUntil.put(job.recordingId(), nanos.getAsLong() + UNREADABLE_WAIT.toNanos());
                    log.warn("녹화 폴더를 읽지 못해 후처리를 {}분 뒤에 다시 한다: recordingId={}", UNREADABLE_WAIT.toMinutes(),
                            job.recordingId());
                }
                case SOURCES_CHANGED -> {
                    log.warn("원본이 없거나 달라 수집부터 다시 확인한다: recordingId={}, {}", job.recordingId(), cause.getMessage());
                    store.awaitSources(job);
                }
                case FAILED, TIMED_OUT -> {
                    long elapsed = attempt.budget.elapsedMs();
                    log.error("녹화 후처리 실패: recordingId={}, stage={}, reason={}, elapsedMs={}, message={}, cause={}",
                            job.recordingId(), attempt.stage, reason, elapsed, cause.getMessage(),
                            (cause.getCause() == null ? cause : cause.getCause()).getClass().getName());
                    store.fail(job, attempt.stage, elapsed);
                }
            }
        } catch (RuntimeException ex) {
            // 녹화는 PROCESSING으로 남는다. 다음 회차가 거둔다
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
                    scanned.add(inspect(work, segment));
                }
                Judgement judgement = RecordingJudge.judge(job.recordingId(), scanned,
                        observations.findByRecording(job.recordingId()), job.stopRequestedAt());
                RecordingResult result = RecordingResult.of(job.recordingId(), job.token(),
                        measure(scanned, judgement));
                if (judgement.hold() != null) {
                    requireUnchanged(); // 검사하는 동안 파일이 사라져 손상으로 보인 것을 확정하지 않는다
                    return ProcessOutcome.withheld(judgement.hold(), result, judgement.gaps());
                }

                stage = ProcessStage.MERGE;
                requireUnchanged();
                long inputBytes = judgement.merged().stream().mapToLong(ScannedFile::sizeBytes).sum();
                // 입력을 검사하는 동안 여유가 줄었을 수 있다
                if (!MergeSpace.canStart(files.usableBytes(), inputBytes, activity.isIdle(), reserved)) {
                    throw new PostprocessException(Reason.NO_SPACE, "병합을 시작할 공간이 없다");
                }
                MergeSpace space = new MergeSpace(inputBytes, reserved);
                work.merge(judgement.merged().stream().map(ScannedFile::segmentId).toList(),
                        MergeSpace.expectedOf(inputBytes),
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

        private ScannedFile inspect(Work work, RecordingSegment segment) throws PostprocessException {
            return new ScannedFile(segment.getId(), startOf(segment), segment.getModifiedAt(), segment.getSizeBytes(),
                    work.inspect(segment));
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
                if (file.status() == FileLookup.Status.UNREADABLE) {
                    throw new PostprocessException(Reason.UNREADABLE, "녹화 폴더를 읽지 못했다");
                }
                if (!file.isFound() || !segment.matches(file.sizeBytes(), file.modifiedAt())) {
                    throw new PostprocessException(Reason.SOURCES_CHANGED, "녹화 파일이 수집할 때와 다르다: " + file.status());
                }
            }
        }
    }
}
