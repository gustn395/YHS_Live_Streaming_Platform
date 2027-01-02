package com.yhs.livestreaming.recording.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import com.yhs.livestreaming.global.persistence.GlobalJpaConfig;
import com.yhs.livestreaming.recording.app.Admission;
import com.yhs.livestreaming.recording.app.FileLookup;
import com.yhs.livestreaming.recording.app.FolderListing;
import com.yhs.livestreaming.recording.app.ObservedFile;
import com.yhs.livestreaming.recording.app.PostprocessRepository;
import com.yhs.livestreaming.recording.app.PostprocessStore;
import com.yhs.livestreaming.recording.app.PostprocessStore.Settlement;
import com.yhs.livestreaming.recording.app.ProcessJob;
import com.yhs.livestreaming.recording.app.ProcessOutcome;
import com.yhs.livestreaming.recording.app.RecordingRepository;
import com.yhs.livestreaming.recording.app.RecordingStore;
import com.yhs.livestreaming.recording.app.RecordingStore.Usage;
import com.yhs.livestreaming.recording.domain.CloseEvidence;
import com.yhs.livestreaming.recording.domain.HoldReason;
import com.yhs.livestreaming.recording.domain.MediaTrack;
import com.yhs.livestreaming.recording.domain.Overrun;
import com.yhs.livestreaming.recording.domain.ProcessStage;
import com.yhs.livestreaming.recording.domain.Recording;
import com.yhs.livestreaming.recording.domain.RecordingFile;
import com.yhs.livestreaming.recording.domain.RecordingGap;
import com.yhs.livestreaming.recording.domain.RecordingGap.GapKind;
import com.yhs.livestreaming.recording.domain.RecordingResult;
import com.yhs.livestreaming.recording.domain.RecordingResult.Measures;
import com.yhs.livestreaming.recording.domain.RecordingResult.ResultFile;
import com.yhs.livestreaming.recording.domain.RecordingSegment;
import com.yhs.livestreaming.recording.domain.RecordingStatus;
import com.yhs.livestreaming.recording.domain.StopReason;
import com.yhs.livestreaming.recording.domain.TimelineEntry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** 실제 PostgreSQL에서 후처리의 선점·확정·무효화(RC-T023·RC-T058). */
@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({GlobalJpaConfig.class, RecordingRepositoryAdapter.class, PostprocessRepositoryAdapter.class,
        RecordingStore.class, PostprocessStore.class,
        PostprocessStorePersistenceTest.Config.class})
@Testcontainers
class PostprocessStorePersistenceTest {

    @TestConfiguration
    static class Config {
        @Bean
        Clock clock() {
            return Clock.systemUTC();
        }
    }

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private static final String HEX = "0123456789abcdef0123456789abcdef";
    private static final BroadcastStatusView BROADCAST =
            new BroadcastStatusView(10, 20, BroadcastState.ENDED, null, HEX);
    private static final Instant MODIFIED = Instant.parse("2026-12-29T00:30:00Z");

    private static final Overrun OVER =
            new Overrun(MODIFIED.minusSeconds(60), true, 60_000, 5, Overrun.Cause.REQUEST_DELAYED);
    private static final Measures NOTES = new Measures(2000, 200, true, false, 700, 90, OVER);

    @Autowired
    private RecordingStore store;
    @Autowired
    private PostprocessStore postprocess;
    @Autowired
    private RecordingRepository recordings;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlatformTransactionManager transactions;

    @AfterEach
    void clean() {
        jdbc.execute("TRUNCATE recordings, recording_segments, recording_results, recording_timeline, recording_gaps "
                + "RESTART IDENTITY CASCADE");
    }

    private static RecordingFile file(int second) {
        return RecordingFile.fromName(HEX, "2026-12-29_00-00-%02d-000000_Z.mp4".formatted(second)).orElseThrow();
    }

    private static FolderListing listing(RecordingFile... files) {
        return FolderListing.of(List.of(files).stream().map(file -> new ObservedFile(file, 100, MODIFIED)).toList());
    }

    /** 파일 둘을 수집해 끝낸 녹화. */
    private long finished() {
        store.register(BROADCAST, Admission.allowed(), List.of(file(1), file(2)));
        long id = recording().getId();
        close(id, file(1), CloseEvidence.INDIRECT);
        close(id, file(2), CloseEvidence.INDIRECT);
        assertThat(store.finishIngest(id, listing(file(1), file(2)), Map.of())).isTrue();
        return id;
    }

    private void close(long id, RecordingFile file, CloseEvidence evidence) {
        store.close(id, file.relativePath(), evidence, Duration.ofSeconds(5), FileLookup.found(100, MODIFIED));
    }

    private Recording recording() {
        return recordings.findByBroadcastId(10).orElseThrow();
    }

    private static ProcessOutcome processed(ProcessJob job) {
        List<TimelineEntry> timeline = new ArrayList<>();
        for (RecordingSegment segment : job.segments()) {
            int i = timeline.size();
            timeline.add(new TimelineEntry(job.recordingId(), i, segment.getId(), i * 1000L, i * 1000L + 1000,
                    segment.getStartedAt()));
        }
        return ProcessOutcome.processed(RecordingResult.of(job.recordingId(), job.token(), NOTES)
                .withFile(new ResultFile("processed/" + HEX + "/" + job.token() + ".mp4", 190, 2000,
                        "a".repeat(64), MODIFIED)), timeline,
                List.of(new RecordingGap(job.recordingId(), MediaTrack.VIDEO, GapKind.UNKNOWN, MODIFIED,
                        MODIFIED.plusSeconds(1))));
    }

    @Test
    void savesWhatWasMeasured() {
        ProcessJob job = postprocess.claim(finished()).orElseThrow();
        assertThat(postprocess.confirm(job, processed(job))).isTrue();
        assertThat(jdbc.queryForMap("SELECT * FROM recording_results"))
                .containsEntry("input_duration_ms", 2000L).containsEntry("input_bytes", 200L)
                .containsEntry("has_audio", true).containsEntry("audio_observed", false)
                .containsEntry("video_interval_ms", 700L).containsEntry("short_audio_loss_ms", 90L).containsEntry("over_cause", "REQUEST_DELAYED")
                .containsEntry("over_estimated", true).containsEntry("over_ms", 60_000L).containsEntry("over_bytes", 5L);
    }

    @Test
    void sumsTheSizeOfTheMergeInputs() {
        assertThat(postprocess.inputBytes(finished())).isEqualTo(200);
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }

    @RepeatedTest(5)
    void onlyOneOfConcurrentWorkersClaimsARecording() throws Exception {
        long id = finished();
        int workers = 8;
        CyclicBarrier start = new CyclicBarrier(workers);
        ExecutorService pool = Executors.newFixedThreadPool(workers);
        try {
            List<Future<Optional<ProcessJob>>> claims = new ArrayList<>();
            for (int i = 0; i < workers; i++) {
                claims.add(pool.submit(() -> {
                    start.await();
                    return postprocess.claim(id);
                }));
            }
            List<ProcessJob> won = new ArrayList<>();
            for (Future<Optional<ProcessJob>> claim : claims) {
                claim.get(20, TimeUnit.SECONDS).ifPresent(won::add);
            }
            assertThat(won).hasSize(1);
            assertThat(won.get(0).segments()).hasSize(2);
            assertThat(recording().getProcessToken()).isEqualTo(won.get(0).token());
            assertThat(postprocess.findProcessable()).isEmpty();
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void confirmsResultTimelineAndGapsTogether() {
        long id = finished();
        assertThat(postprocess.findProcessable()).extracting(PostprocessRepository.Candidate::recordingId).containsExactly(id);
        ProcessJob job = postprocess.claim(id).orElseThrow();

        assertThat(postprocess.confirm(job, processed(job))).isTrue();

        assertThat(recording().getStatus()).isEqualTo(RecordingStatus.PROCESSED);
        assertThat(count("recording_results")).isEqualTo(1);
        assertThat(count("recording_timeline")).isEqualTo(2);
        assertThat(count("recording_gaps")).isEqualTo(1);
        assertThat(postprocess.settle(job)).isEqualTo(Settlement.CONFIRMED);
    }

    /** 결과를 만드는 동안 늦은 Hook이 새 포함 대상을 알리면 이전 입력으로 만든 결과를 확정하지 않는다. */
    @Test
    void lateIncludedFileRevokesTheRunningJob() {
        long id = finished();
        ProcessJob job = postprocess.claim(id).orElseThrow();

        store.register(BROADCAST, Admission.allowed(), List.of(file(3)));

        assertThat(postprocess.confirm(job, processed(job))).isFalse();
        assertThat(postprocess.settle(job)).isEqualTo(Settlement.LOST);
        assertThat(count("recording_results")).isZero();
        assertThat(recording().getStatus()).isEqualTo(RecordingStatus.RECORDING);
        assertThat(recording().getResultInvalidatedAt()).isNull();
        assertThat(recording().getIngestFinishedAt()).isNull();
    }

    @Test
    void lateIncludedFileInvalidatesAConfirmedResult() {
        long id = finished();
        ProcessJob job = postprocess.claim(id).orElseThrow();
        postprocess.confirm(job, processed(job));

        store.register(BROADCAST, Admission.allowed(), List.of(file(3)));

        assertThat(recording().getStatus()).isEqualTo(RecordingStatus.RECORDING);
        assertThat(recording().getResultInvalidatedAt()).isNotNull();
        close(id, file(3), CloseEvidence.HOOK);
        assertThat(store.finishIngest(id, listing(file(1), file(2), file(3)), Map.of())).isTrue();
        ProcessJob again = postprocess.claim(id).orElseThrow();
        assertThat(again.segments()).as("늦은 파일까지 다시 병합한다").hasSize(3);
        assertThat(postprocess.confirm(again, processed(again))).isTrue();
        assertThat(postprocess.findProcessable()).as("같은 변경으로 반복하지 않는다").isEmpty();
    }

    /** 원본이 돌아와 결과가 무효가 된 뒤 다시 사라져도 보류로 끝난다. 무효 표시가 남으면 제약이 저장을 막는다. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aSourceThatDisappearsAgainIsWithheldAgain(boolean stopped) {
        store.register(BROADCAST, Admission.allowed(), List.of(file(1), file(2)));
        long id = recording().getId();
        if (stopped) {
            store.requestStop(id, StopReason.DURATION_LIMIT, listing(file(1), file(2)), new Usage(1, 1));
            store.resolveBoundary(id, listing(file(1), file(2)));
            store.markStopApplied(id);
        }
        close(id, file(1), CloseEvidence.HOOK);
        close(id, file(2), CloseEvidence.HOOK);
        for (int round = 0; round < 2; round++) {
            store.addSourceMissing(id, listing(file(2)), Duration.ofHours(24));
            if (stopped) {
                store.markStopConfigRemoved(id);
            }
            assertThat(recording().getStatus()).isEqualTo(RecordingStatus.WITHHELD);
            assertThat(recording().getHoldReason()).isEqualTo(HoldReason.LOST);
            assertThat(recording().getResultInvalidatedAt()).isNull();
            if (round == 0) {
                store.reopenReturned(id, listing(file(1), file(2)));
                assertThat(recording().getResultInvalidatedAt()).isNotNull();
            }
        }
    }

    /** 간접 증거로 마감한 구간의 완료 Hook이 뒤늦게 와도 파일이 그대로면 결과는 유효하다. */
    @Test
    void duplicateAndLateHooksForUnchangedFilesKeepTheResult() {
        long id = finished();
        ProcessJob job = postprocess.claim(id).orElseThrow();
        close(id, file(1), CloseEvidence.HOOK);
        assertThat(postprocess.confirm(job, processed(job))).isTrue();

        close(id, file(1), CloseEvidence.HOOK);
        close(id, file(2), CloseEvidence.HOOK);
        store.register(BROADCAST, Admission.allowed(), List.of(file(1), file(2)));

        assertThat(recording().getStatus()).isEqualTo(RecordingStatus.PROCESSED);
        assertThat(recording().getResultInvalidatedAt()).isNull();
        assertThat(recordings.findSegments(id)).allMatch(s -> s.getCloseEvidence() == CloseEvidence.HOOK);
    }

    @Test
    void lateHookForAChangedFileInvalidatesTheResult() {
        long id = finished();
        ProcessJob job = postprocess.claim(id).orElseThrow();
        postprocess.confirm(job, processed(job));

        store.close(id, file(2).relativePath(), CloseEvidence.HOOK, Duration.ofSeconds(9),
                FileLookup.found(180, MODIFIED.plusSeconds(4)));

        assertThat(recording().getStatus()).isEqualTo(RecordingStatus.RECORDING);
        assertThat(recording().getResultInvalidatedAt()).isNotNull();
    }

    @Test
    void newExcessFileDoesNotInvalidateTheResult() {
        store.register(BROADCAST, Admission.allowed(), List.of(file(1)));
        long id = recording().getId();
        store.requestStop(id, StopReason.DURATION_LIMIT, listing(file(1)), new Usage(1, 1));
        store.resolveBoundary(id, listing(file(1)));
        close(id, file(1), CloseEvidence.HOOK);
        store.finishIngest(id, listing(file(1)), Map.of());
        store.markStopApplied(id);
        store.markStopConfigRemoved(id);
        ProcessJob job = postprocess.claim(id).orElseThrow();
        assertThat(postprocess.confirm(job, processed(job))).isTrue();

        store.register(BROADCAST, Admission.allowed(), List.of(file(3)));
        close(id, file(3), CloseEvidence.HOOK);

        assertThat(recording().getStatus()).isEqualTo(RecordingStatus.PROCESSED);
        assertThat(recordings.findSegments(id)).hasSize(2);
    }

    /** 처리하는 동안 트랜잭션이나 행 잠금이 없어야 Hook이 같은 녹화를 바꿀 수 있다. */
    @Test
    void holdsNoRowLockWhileAJobIsRunning() {
        long id = finished();
        postprocess.claim(id).orElseThrow();

        new TransactionTemplate(transactions).executeWithoutResult(status -> assertThat(jdbc.queryForList(
                "SELECT id FROM recordings WHERE id = ? FOR UPDATE NOWAIT", Long.class, id)).containsExactly(id));
        assertThat(count("pg_stat_activity WHERE state = 'idle in transaction' AND datname = current_database()")).isZero();
    }

    /** DB 반영이 실패하면 모두 되돌아가고, 같은 결과로 다시 확정할 수 있다. */
    @Test
    void failedConfirmLeavesNothingAndCanBeRepeatedWithTheSameResult() {
        long id = finished();
        ProcessJob job = postprocess.claim(id).orElseThrow();
        jdbc.execute("ALTER TABLE recording_gaps ADD CONSTRAINT ck_test_fail CHECK (false)");
        try {
            assertThatThrownBy(() -> postprocess.confirm(job, processed(job)))
                    .isInstanceOf(DataIntegrityViolationException.class);
        } finally {
            jdbc.execute("ALTER TABLE recording_gaps DROP CONSTRAINT ck_test_fail");
        }
        assertThat(count("recording_results")).isZero();
        assertThat(count("recording_timeline")).isZero();
        assertThat(postprocess.settle(job)).isEqualTo(Settlement.PENDING);

        assertThat(postprocess.confirm(job, processed(job))).isTrue();
        assertThat(count("recording_timeline")).isEqualTo(2);
    }

    /** 커밋 결과를 모를 때는 진행 중인 트랜잭션이 끝난 뒤의 사실로 판정한다. */
    @Test
    void settlementWaitsForAnInFlightCommit() throws Exception {
        long id = finished();
        ProcessJob job = postprocess.claim(id).orElseThrow();
        CountDownLatch written = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> confirming = pool.submit(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
                postprocess.confirm(job, processed(job));
                written.countDown();
                try {
                    release.await(20, TimeUnit.SECONDS);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            }));
            assertThat(written.await(20, TimeUnit.SECONDS)).isTrue();
            Future<Settlement> settlement = pool.submit(() -> postprocess.settle(job));
            Thread.sleep(300);
            assertThat(settlement.isDone()).isFalse();
            release.countDown();
            confirming.get(20, TimeUnit.SECONDS);
            assertThat(settlement.get(20, TimeUnit.SECONDS)).isEqualTo(Settlement.CONFIRMED);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void reprocessingReplacesTheResultAndAnOldJobCannotOverwriteIt() {
        long id = finished();
        ProcessJob old = postprocess.claim(id).orElseThrow();
        postprocess.release(old);
        ProcessJob current = postprocess.claim(id).orElseThrow();

        assertThat(postprocess.confirm(old, processed(old))).isFalse();
        assertThat(postprocess.confirm(current, processed(current))).isTrue();
        assertThat(postprocess.confirm(old, processed(old))).isFalse();
        // 다시 처리해도 이전 결과가 남지 않고 한 벌이다
        jdbc.update("UPDATE recordings SET status = 'RECORDING' WHERE id = ?", id);
        ProcessJob again = postprocess.claim(id).orElseThrow();
        assertThat(postprocess.confirm(again, processed(again))).isTrue();

        assertThat(count("recording_results")).isEqualTo(1);
        assertThat(count("recording_timeline")).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT process_token FROM recording_results", String.class))
                .isEqualTo(again.token());
    }

    @Test
    void withheldAndFailedJobsKeepTheirReason() {
        long id = finished();
        ProcessJob job = postprocess.claim(id).orElseThrow();
        assertThat(postprocess.confirm(job, ProcessOutcome.withheld(HoldReason.UNDETERMINED,
                RecordingResult.of(id, job.token(), NOTES), List.of()))).isTrue();
        assertThat(recording().getHoldReason()).isEqualTo(HoldReason.UNDETERMINED);
        assertThat(jdbc.queryForObject("SELECT relative_path FROM recording_results", String.class)).isNull();

        jdbc.update("UPDATE recordings SET status = 'RECORDING', hold_reason = NULL WHERE id = ?", id);
        ProcessJob failing = postprocess.claim(id).orElseThrow();
        assertThat(postprocess.fail(failing, ProcessStage.MERGE, 1234)).isTrue();
        assertThat(recording().getFailedStage()).isEqualTo(ProcessStage.MERGE);
        assertThat(recording().getFailedElapsedMs()).isEqualTo(1234);
    }

    /** 판정 기준이 바뀌어도 이미 보류한 녹화는 스스로 다시 처리하지 않는다(RC-D090). */
    @Test
    void aWithheldRecordingIsNotProcessedAgain() {
        long id = finished();
        ProcessJob job = postprocess.claim(id).orElseThrow();
        assertThat(postprocess.confirm(job, ProcessOutcome.withheld(HoldReason.LOST,
                RecordingResult.of(id, job.token(), NOTES), List.of()))).isTrue();

        assertThat(postprocess.findProcessable()).isEmpty();
        assertThat(postprocess.claim(id)).isEmpty();
        assertThat(recording().getStatus()).isEqualTo(RecordingStatus.WITHHELD);
    }

    // ---- 고착과 재시도(RC-T027·RC-T070) ----

    @Test
    void anInterruptedJobIsRecoveredOnceAndWaitsForItsRetry() {
        long id = finished();
        ProcessJob lost = postprocess.claim(id).orElseThrow();

        assertThat(postprocess.recoverInterrupted()).isEqualTo(1);

        assertThat(recording().getFailedStage()).isEqualTo(ProcessStage.INTERRUPTED);
        assertThat(recording().getFailureCount()).isEqualTo(1);
        assertThat(postprocess.recoverInterrupted()).isZero();
        assertThat(postprocess.findProcessable()).isEmpty();
        assertThat(postprocess.confirm(lost, processed(lost))).as("거둔 작업은 확정하지 못한다").isFalse();

        jdbc.update("UPDATE recordings SET next_retry_at = now() - interval '1 second'");
        assertThat(postprocess.findProcessable()).hasSize(1);
        ProcessJob retry = postprocess.claim(id).orElseThrow();
        assertThat(postprocess.confirm(retry, processed(retry))).isTrue();
        assertThat(count("recording_results")).isEqualTo(1);
    }

    @Test
    void retriesComeAfterFirstAttempts() {
        long failed = finished();
        postprocess.fail(postprocess.claim(failed).orElseThrow(), ProcessStage.MERGE, 1);
        jdbc.update("UPDATE recordings SET next_retry_at = now() - interval '1 hour', "
                + "ingest_finished_at = now() - interval '1 day'");
        jdbc.update("INSERT INTO recordings (broadcast_id, owner_id, stream_path_id, status, admitted, boundary_state, "
                + "ingest_finished_at, created_at, updated_at) VALUES (11, 20, ?, 'RECORDING', true, 'NOT_REQUESTED', "
                + "now(), now(), now())", "f".repeat(32));
        jdbc.update("INSERT INTO recording_segments (recording_id, relative_path, start_order, started_at, "
                + "registered_after_stop, created_at, updated_at) SELECT id, 'live/' || stream_path_id || "
                + "'/2026-12-29_00-00-01-000000_Z.mp4', 1, now(), false, now(), now() FROM recordings "
                + "WHERE broadcast_id = 11");

        assertThat(postprocess.findProcessable()).extracting(PostprocessRepository.Candidate::broadcastId)
                .containsExactly(11L, 10L);
    }

    @Test
    void aJobWhoseSourcesAreGoneReturnsToIngest() {
        long id = finished();
        ProcessJob job = postprocess.claim(id).orElseThrow();

        assertThat(postprocess.awaitSources(job)).isTrue();

        assertThat(recordings.findOpen()).extracting(Recording::getId).containsExactly(id);
        assertThat(postprocess.confirm(job, processed(job))).isFalse();
    }

    /** 결과 행이 가리키거나 처리 중인 작업의 것이면 쓰는 것이고, 녹화가 없으면 DB를 잘못 연결했을 수 있다(RC-T074). */
    @Test
    void aResultIsUnusedOnlyWhenItsRecordingPointsElsewhere() {
        long id = finished();
        ProcessJob old = postprocess.claim(id).orElseThrow();
        String oldPath = "processed/" + HEX + "/" + old.token() + ".mp4";
        assertThat(postprocess.isUnusedResult(HEX, oldPath)).as("처리 중").isFalse();
        postprocess.release(old);
        assertThat(postprocess.isUnusedResult(HEX, oldPath)).isTrue();

        ProcessJob current = postprocess.claim(id).orElseThrow();
        postprocess.confirm(current, processed(current));
        String path = "processed/" + HEX + "/" + current.token() + ".mp4";
        assertThat(postprocess.isUnusedResult(HEX, path)).isFalse();
        assertThat(postprocess.isUnusedResult(HEX, oldPath)).isTrue();
        assertThat(postprocess.isUnusedResult("f".repeat(32), "processed/" + "f".repeat(32) + "/" + old.token()
                + ".mp4")).isFalse();
        assertThat(postprocess.inputBytesOf(HEX)).isEqualTo(200);
        assertThat(postprocess.inputBytesOf("f".repeat(32))).isZero();
    }

    /** 새 상태의 행은 이전 Backend가 읽는 주기 검사 목록에 들어갈 수 없다. */
    @Test
    void databaseRejectsAPostprocessedRowThatIsStillOpen() {
        long id = finished();
        postprocess.claim(id).orElseThrow();
        assertThat(recordings.findOpen()).isEmpty();
        assertThatThrownBy(() -> jdbc.update("UPDATE recordings SET ingest_finished_at = NULL WHERE id = ?", id))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
