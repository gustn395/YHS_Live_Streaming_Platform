package com.yhs.livestreaming.recording.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.yhs.livestreaming.recording.app.PostprocessException.Reason;
import com.yhs.livestreaming.recording.app.PostprocessMedia.Leftovers;
import com.yhs.livestreaming.recording.app.PostprocessMedia.UnprovenMerge;
import com.yhs.livestreaming.recording.app.PostprocessRepository.Candidate;
import com.yhs.livestreaming.recording.app.PostprocessStore.Settlement;
import com.yhs.livestreaming.recording.domain.CloseEvidence;
import com.yhs.livestreaming.recording.domain.FileScan;
import com.yhs.livestreaming.recording.domain.FileScan.Damage;
import com.yhs.livestreaming.recording.domain.FileScan.TrackFormat;
import com.yhs.livestreaming.recording.domain.HoldReason;
import com.yhs.livestreaming.recording.domain.MediaTrack;
import com.yhs.livestreaming.recording.domain.ProcessStage;
import com.yhs.livestreaming.recording.domain.RecordingFile;
import com.yhs.livestreaming.recording.domain.RecordingSegment;
import com.yhs.livestreaming.recording.domain.ScannedFile;
import com.yhs.livestreaming.recording.domain.TimelineEntry;
import com.yhs.livestreaming.recording.domain.TrackScan;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.function.LongPredicate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.util.ReflectionTestUtils;

/** 후처리의 순서와 실패 처리(RC-T017·RC-T058·RC-T059). */
class PostprocessServiceTest {

    private static final String HEX = "0123456789abcdef0123456789abcdef";
    private static final long GB = 1_000_000_000L;
    private static final Instant MODIFIED = Instant.parse("2026-12-29T01:00:00Z");

    private final PostprocessStore store = mock(PostprocessStore.class);
    private final PublishObservationStore observations = mock(PublishObservationStore.class);
    private final RecordingFiles files = mock(RecordingFiles.class);
    private final RecordingActivity activity = mock(RecordingActivity.class);
    private final ReplayEligibility eligibility = mock(ReplayEligibility.class);
    private final FakeMedia media = new FakeMedia();
    private final List<String> events = new ArrayList<>();
    private long now;
    private PostprocessService service;

    private class FakeMedia implements PostprocessMedia {
        private boolean ready = true;
        private Damage damage = Damage.NONE;
        private Reason failInspect;
        private Reason failMerge;
        private Reason failVerify;
        private Runnable duringMerge = () -> { };
        private Runnable duringInspect = () -> { };
        private List<Long> offsets = List.of(0L, 10_000_000L);

        private Leftovers leftovers = new Leftovers(List.of(), List.of(), false);
        private int sweeps;

        @Override
        public Optional<Leftovers> findLeftovers() {
            sweeps++;
            return Optional.ofNullable(leftovers);
        }

        @Override
        public boolean isReady() {
            return ready;
        }

        @Override
        public Work open(ProcessJob job, Budget budget) {
            events.add("open " + job.recordingId());
            return new Work() {
                @Override
                public FileScan inspect(RecordingSegment segment) throws PostprocessException {
                    events.add("inspect");
                    ready = failInspect != Reason.UNAVAILABLE;
                    fail(failInspect);
                    duringInspect.run();
                    TrackScan track = new TrackScan(1, 0, 10_000_000, List.of(), List.of(), 0, 0);
                    return new FileScan(damage, List.of(new TrackFormat(MediaTrack.VIDEO, "h264", "")), track,
                            TrackScan.EMPTY);
                }

                @Override
                public void merge(List<Long> segmentIds, long expectedBytes, LongPredicate mustStop) throws PostprocessException {
                    events.add("merge " + segmentIds);
                    duringMerge.run();
                    budget.remaining();
                    if (mustStop.test(0)) {
                        throw new PostprocessException(Reason.NO_SPACE, "test");
                    }
                    fail(failMerge);
                }

                @Override
                public Merged verify() throws PostprocessException {
                    events.add("verify");
                    fail(failVerify);
                    return new Merged(offsets, 20_000, 190, "a".repeat(64), MODIFIED);
                }

                @Override
                public String publish() {
                    events.add("publish");
                    return "processed/" + HEX + "/" + job.token() + ".mp4";
                }

                @Override
                public void close() {
                    events.add("close");
                }
            };
        }

        @Override
        public void deleteResult(ProcessJob job) {
            events.add("delete");
        }
    }

    private static void fail(Reason reason) throws PostprocessException {
        if (reason != null) {
            throw new PostprocessException(reason, "test");
        }
    }

    @BeforeEach
    void setUp() {
        RecordingProperties properties = new RecordingProperties("hook-secret-0123456789abcdefghijklm",
                "streaming-secret-0123456789abcdefgh", "api-secret-0123456789abcdefghijklmno", null,
                URI.create("http://127.0.0.1:1"), null, null, null, null, null, null, null);
        service = new PostprocessService(store, observations, media, files, activity, eligibility, properties,
                () -> now, millis -> { });
        given(eligibility.isPublishable(anyLong(), anyLong())).willReturn(true);
        given(files.usableBytes()).willReturn(OptionalLong.of(100 * GB));
        given(files.find(any())).willReturn(FileLookup.found(100, MODIFIED));
        given(store.confirm(any(), any())).willReturn(true);
        candidates(1);
    }

    private void candidates(long... ids) {
        List<Candidate> found = new ArrayList<>();
        for (long id : ids) {
            found.add(new Candidate(id, id, 20));
            given(store.inputBytes(id)).willReturn(GB);
            given(store.claim(id)).willReturn(Optional.of(new ProcessJob(id, id, HEX, "token-" + id,
                    List.of(segment(1, 0), segment(2, 10)), null, null)));
        }
        given(store.findProcessable()).willReturn(found);
    }

    private static RecordingSegment segment(long id, int second) {
        RecordingFile file = RecordingFile.fromName(HEX, "2026-12-29_00-00-%02d-000000_Z.mp4".formatted(second))
                .orElseThrow();
        RecordingSegment segment = RecordingSegment.open(1, file, false, false);
        ReflectionTestUtils.setField(segment, "id", id);
        segment.close(CloseEvidence.HOOK, Duration.ofSeconds(10), 100, MODIFIED, MODIFIED);
        return segment;
    }

    private ProcessOutcome confirmed() {
        ArgumentCaptor<ProcessOutcome> outcome = ArgumentCaptor.forClass(ProcessOutcome.class);
        verify(store).confirm(any(), outcome.capture());
        return outcome.getValue();
    }

    @Test
    void inspectsEverythingBeforeMergingAndConfirmsAfterPublishing() {
        service.tick();

        assertThat(events).containsExactly("open 1", "inspect", "inspect", "merge [1, 2]", "verify", "publish",
                "close");
        ProcessOutcome outcome = confirmed();
        assertThat(outcome.holdReason()).isNull();
        assertThat(outcome.result().getRelativePath()).isEqualTo("processed/" + HEX + "/token-1.mp4");
        assertThat(outcome.result().getMeasures().inputDurationMs()).isEqualTo(20_000);
        assertThat(outcome.result().getMeasures().inputBytes()).isEqualTo(200);
        assertThat(outcome.timeline()).extracting(TimelineEntry::getVideoStartMs).containsExactly(0L, 10_000L);
        verify(store, never()).fail(any(), any(), anyLong());
    }

    @Test
    void aHeldRecordingIsNotMerged() {
        media.damage = Damage.BROKEN;
        service.tick();
        assertThat(events).containsExactly("open 1", "inspect", "inspect", "close");
        assertThat(confirmed().holdReason()).isEqualTo(HoldReason.LOST);
    }

    @Test
    void doesNothingWithoutFfmpeg() {
        media.ready = false;
        service.tick();
        verify(store, never()).findProcessable();
    }

    @Test
    void skipsBroadcastsThatCannotBePublishedAnyMore() {
        given(eligibility.isPublishable(1, 20)).willReturn(false);
        service.tick();
        verify(store, never()).claim(1);
    }

    @Test
    void recordsTheStageThatFailed() {
        media.failMerge = Reason.FAILED;
        media.duringMerge = () -> now += Duration.ofSeconds(3).toNanos();
        service.tick();
        verify(store).fail(any(), eq(ProcessStage.MERGE), eq(3_000L));
        assertThat(events).endsWith("close");

        media.failMerge = null;
        media.failVerify = Reason.FAILED;
        service.tick();
        verify(store).fail(any(), eq(ProcessStage.VERIFY), anyLong());

        media.failInspect = Reason.TIMED_OUT;
        service.tick();
        verify(store).fail(any(), eq(ProcessStage.INSPECT), anyLong());
        verify(store, never()).confirm(any(), any());
    }

    @Test
    void thirtyMinutesCoverTheWholeRecording() {
        media.duringMerge = () -> now += Duration.ofMinutes(30).toNanos();
        service.tick();
        verify(store).fail(any(), eq(ProcessStage.MERGE), eq(1_800_000L));
    }

    @Test
    void aFileThatDiffersFromTheDatabaseIsNotMerged() {
        given(files.find(any())).willReturn(FileLookup.found(101, MODIFIED));
        service.tick();
        verify(store).awaitSources(any());
        verify(store, never()).fail(any(), any(), anyLong());
        assertThat(events).doesNotContain("merge [1, 2]");
    }

    @Test
    void aFileThatChangedWhileMergingDiscardsTheResult() {
        media.duringMerge = () -> given(files.find(any())).willReturn(FileLookup.found(101, MODIFIED));
        service.tick();
        verify(store).awaitSources(any());
        assertThat(events).doesNotContain("publish").endsWith("close");
    }

    /** 이름을 확정한 뒤에 실패하면 아무도 쓰지 않는 완성본이 남는다. */
    @Test
    void publishesOnlyWhenNothingElseCanFail() {
        media.offsets = List.of();
        service.tick();
        verify(store).fail(any(), eq(ProcessStage.VERIFY), anyLong());
        assertThat(events).doesNotContain("publish").endsWith("close");
    }

    @Test
    void oneBrokenRecordingDoesNotStopTheNext() {
        candidates(1, 2);
        given(store.claim(1)).willThrow(new DataAccessResourceFailureException("test"));
        service.tick();
        assertThat(events).startsWith("open 2").contains("publish");
        given(store.fail(any(), any(), anyLong())).willThrow(new DataAccessResourceFailureException("test"));
        media.failVerify = Reason.FAILED;
        candidates(3, 4);
        service.tick();
        assertThat(events).contains("open 3", "open 4");
    }

    // 확정의 불확실(④ 조건 2)

    @Test
    void aRejectedConfirmationDeletesOnlyItsOwnResult() {
        given(store.confirm(any(), any())).willReturn(false);
        service.tick();
        assertThat(events).endsWith("delete");
    }

    @Test
    void anUnclearCommitIsCheckedBeforeDeleting() {
        given(store.confirm(any(), any())).willThrow(new DataAccessResourceFailureException("test"));
        given(store.settle(any())).willReturn(Settlement.CONFIRMED);
        service.tick();
        assertThat(events).as("커밋됐다").doesNotContain("delete");

        given(store.settle(any())).willReturn(Settlement.LOST);
        service.tick();
        assertThat(events).as("다른 작업으로 넘어갔다").endsWith("delete");
    }

    @Test
    void aPendingCommitIsTriedAgain() {
        given(store.confirm(any(), any())).willThrow(new DataAccessResourceFailureException("test")).willReturn(true);
        given(store.settle(any())).willReturn(Settlement.PENDING);
        service.tick();
        verify(store, times(2)).confirm(any(), any());
        assertThat(events).doesNotContain("delete");
    }

    @Test
    void keepsTheFileWhenTheDatabaseStaysUnreachable() {
        given(store.confirm(any(), any())).willThrow(new DataAccessResourceFailureException("test"));
        given(store.settle(any())).willThrow(new DataAccessResourceFailureException("test"));
        service.tick();
        assertThat(events).as("정상일 수 있는 결과를 지우지 않는다").doesNotContain("delete");
        verify(store, never()).fail(any(), any(), anyLong());
    }

    /** DB에 닿는데도 확정되지 않으면 실패로 남기고, 쓰이지 않는 것이 확실한 결과를 지운다. */
    @Test
    void aConfirmationThatKeepsFailingIsRecorded() {
        given(store.confirm(any(), any())).willThrow(new DataAccessResourceFailureException("test"));
        given(store.settle(any())).willReturn(Settlement.PENDING);
        given(store.fail(any(), any(), anyLong())).willReturn(true);
        service.tick();
        verify(store).fail(any(), eq(ProcessStage.CONFIRM), anyLong());
        assertThat(events).endsWith("delete");

        events.clear();
        given(store.fail(any(), any(), anyLong())).willReturn(false);
        service.tick();
        assertThat(events).as("그 사이 상태가 바뀌었다").doesNotContain("delete");
    }

    @Test
    void aWithheldOutcomeThatCannotBeConfirmedFailsAtConfirm() {
        media.damage = Damage.BROKEN;
        given(store.confirm(any(), any())).willThrow(new DataAccessResourceFailureException("test"));
        given(store.settle(any())).willReturn(Settlement.PENDING);
        service.tick();
        verify(store).fail(any(), eq(ProcessStage.CONFIRM), anyLong());
    }

    // 고착, 재시도, 사라진 원본(RC-T017·RC-T070·RC-T071)

    /** 후처리 스레드는 하나라 회차를 시작할 때 남은 처리 중 작업에는 주인이 없다. */
    @Test
    void recoversInterruptedJobsBeforeAnythingElse() {
        media.ready = false;
        service.tick();
        verify(store).recoverInterrupted();
    }

    @Test
    void aMissingSourceGoesBackToIngestInsteadOfFailing() {
        given(files.find(any())).willReturn(FileLookup.missing());
        service.tick();
        verify(store).awaitSources(any());
        verify(store, never()).fail(any(), any(), anyLong());
    }

    @Test
    void anUnreadableFolderIsNotAFailureAndIsTriedLater() {
        given(files.find(any())).willReturn(FileLookup.unreadable());
        service.tick();
        now = Duration.ofMinutes(9).toNanos();
        service.tick();
        verify(store, times(1)).release(any());
        verify(store, never()).fail(any(), any(), anyLong());
        verify(store, never()).awaitSources(any());

        now = Duration.ofMinutes(10).toNanos();
        given(files.find(any())).willReturn(FileLookup.found(100, MODIFIED));
        service.tick();
        assertThat(events).contains("publish");
    }

    /** 검사하는 동안 폴더가 사라지면 모든 파일이 손상으로 보인다. 그것을 유실로 확정하면 되돌아오지 않는다. */
    @Test
    void aFolderLostDuringInspectionIsNotJudgedAsALoss() {
        media.damage = Damage.BROKEN;
        media.duringInspect = () -> given(files.find(any())).willReturn(FileLookup.unreadable());
        service.tick();
        verify(store, never()).confirm(any(), any());
        verify(store).release(any());
    }

    /** 재시도가 도는 동안 수집을 마친 녹화가 남은 재시도보다 먼저다. */
    @Test
    void readsTheQueueAgainAfterEachRecording() {
        candidates(1, 2);
        List<Candidate> before = store.findProcessable();
        candidates(3);
        List<Candidate> after = List.of(new Candidate(3, 3, 20), new Candidate(2, 2, 20));
        given(store.findProcessable()).willReturn(before).willReturn(after);
        service.tick();
        assertThat(events.stream().filter(event -> event.startsWith("open")).toList())
                .containsExactly("open 1", "open 3", "open 2");
    }

    // 공개 뒤 늦은 파일(RC-T073)

    private void late() {
        candidates();
        LateFile late = new LateFile(7, 7, HEX, segment(3, 20));
        given(store.findLateFiles()).willReturn(List.of(late)).willReturn(List.of());
    }

    private Optional<ScannedFile> judged() {
        ArgumentCaptor<Optional<ScannedFile>> scan = ArgumentCaptor.captor();
        verify(store).judgeLate(any(), scan.capture());
        return scan.getValue();
    }

    @Test
    void inspectsALateFileAndLetsTheStoreJudge() {
        late();
        service.tick();
        assertThat(events).containsExactly("open 7", "inspect", "close");
        assertThat(judged()).map(ScannedFile::segmentId).contains(3L);
    }

    @ParameterizedTest
    @EnumSource(value = Reason.class, names = {"FAILED", "TIMED_OUT"})
    @ExtendWith(OutputCaptureExtension.class)
    void aLateFileThatCannotBeInspectedProvesNothing(Reason reason, CapturedOutput output) {
        late();
        media.failInspect = reason;
        service.tick();
        assertThat(judged()).isEmpty();
        assertThat(output).as("검사하지 못한 것과 손상을 로그로 구분한다").contains("늦은 녹화 파일을 검사하지 못했다", "reason=" + reason);
    }

    @Test
    void aBrokenLateFileProvesNothing() {
        late();
        media.damage = Damage.BROKEN;
        service.tick();
        assertThat(judged()).isEmpty();
    }

    /** 파일을 읽지 못했거나 그 사이 바뀌었거나 멈췄으면 판정하지 않고 10분 뒤에 다시 본다. */
    @Test
    void aLateFileThatCannotBeReadIsJudgedLater() {
        given(files.find(any())).willReturn(FileLookup.unreadable());
        notJudgedUntilLater();
        assertThat(events).isEmpty();
        judgedAfterTheWait();
    }

    @Test
    void aLateFileThatDiffersFromTheDatabaseIsJudgedLater() {
        given(files.find(any())).willReturn(FileLookup.found(101, MODIFIED));
        notJudgedUntilLater();
        assertThat(events).isEmpty();
        judgedAfterTheWait();
    }

    @Test
    void aCancelledInspectionOfALateFileIsRepeatedLater() {
        media.failInspect = Reason.CANCELLED;
        notJudgedUntilLater();
        assertThat(events).containsExactly("open 7", "inspect", "close");
        judgedAfterTheWait();
    }

    private void notJudgedUntilLater() {
        late();
        service.tick();
        verify(files).find(any());
        late();
        now += Duration.ofMinutes(10).toNanos() - 1;
        service.tick();
        verify(files).find(any());
        verify(store, never()).judgeLate(any(), any());
    }

    private void judgedAfterTheWait() {
        given(files.find(any())).willReturn(FileLookup.found(100, MODIFIED));
        media.failInspect = null;
        late();
        now += 1;
        service.tick();
        assertThat(judged()).isPresent();
    }

    @Test
    void lateFilesWaitForTheQueue() {
        late();
        candidates(1);
        service.tick();
        assertThat(events).startsWith("open 1").contains("open 7");
    }

    // FFmpeg 환경(RC-D045 (4))

    @Test
    void anUnusableProgramIsNotAFailureAndStopsTheRound() {
        candidates(1, 2);
        media.failInspect = Reason.UNAVAILABLE;
        service.tick();
        verify(store).release(any());
        verify(store, never()).fail(any(), any(), anyLong());
        verify(store, never()).claim(2);
    }

    // 공간(RC-D046)

    @Test
    void checksTheStartConditionAgainRightBeforeMerging() {
        given(files.usableBytes()).willReturn(OptionalLong.of(100 * GB)).willReturn(OptionalLong.empty());
        service.tick();
        verify(store).release(any());
        assertThat(events).doesNotContain("merge [1, 2]").endsWith("close");
    }

    @Test
    void waitsForSpaceWhileOthersContinue() {
        candidates(1, 2);
        given(store.inputBytes(1)).willReturn(4 * GB);
        given(files.usableBytes()).willReturn(OptionalLong.of(13 * GB));
        service.tick();
        verify(store, never()).claim(1);
        assertThat(events).startsWith("open 2");

        candidates(1);
        given(files.usableBytes()).willReturn(OptionalLong.of(100 * GB));
        for (int second = 290; second < 320; second += 10) {
            now = Duration.ofSeconds(second).toNanos();
            service.tick();
        }
        verify(store, never()).claim(1);
        now = Duration.ofSeconds(320).toNanos();
        service.tick();
        verify(store).claim(1);
    }

    @Test
    void usesTheLowerFloorOnlyWhileNothingIsRecorded() {
        given(files.usableBytes()).willReturn(OptionalLong.of(5 * GB));
        given(activity.isIdle()).willReturn(true);
        media.duringMerge = () -> given(activity.isIdle()).willReturn(false);
        service.tick();
        verify(store).release(any());
        verify(store, never()).fail(any(), any(), anyLong());
        assertThat(events).as("녹화가 시작돼 멈췄다").doesNotContain("verify").endsWith("close");

        media.duringMerge = () -> { };
        given(activity.isIdle()).willReturn(true);
        service.tick();
        verify(store, times(1)).claim(1);
    }

    // 남은 FFmpeg와 쓰지 않는 결과(RC-T074·RC-T076)

    private static UnprovenMerge unproven(Long expected, Long written) {
        return new UnprovenMerge(HEX, "old", expected, written);
    }

    private void unproven(UnprovenMerge... merges) {
        media.leftovers = new Leftovers(List.of(merges), List.of(), false);
    }

    @Test
    void waitsAtMostTenMinutesForAMergeThatMayStillBeRunning() {
        unproven(unproven(GB, 0L));
        service.tick();
        now = Duration.ofMinutes(10).toNanos() - 1;
        service.tick();
        verify(store, never()).claim(anyLong());

        now = Duration.ofMinutes(10).toNanos();
        service.tick();
        assertThat(events).contains("publish");
    }

    @Test
    void startsAsSoonAsTheOldMergeHasEnded() {
        unproven(unproven(GB, 0L));
        service.tick();
        unproven();
        now = Duration.ofSeconds(10).toNanos();
        service.tick();
        assertThat(events).contains("publish");
    }

    /** 10 + 1 + 이번 1.1 + 남은 것의 합. 10분이 지나도 채우지 못하면 시작하지 않는다. */
    @Test
    void addsUpEveryUnprovenMergeEvenAfterTheDelay() {
        given(store.inputBytesOf(HEX)).willReturn(2 * GB);
        unproven(unproven(4 * GB, GB), unproven(4 * GB, null), unproven(null, null));
        long needed = 12_100_000_000L + 3 * GB + 4 * GB + 2_200_000_000L;
        given(files.usableBytes()).willReturn(OptionalLong.of(needed - 1));
        service.tick();
        now = Duration.ofHours(1).toNanos();
        service.tick();
        verify(store, never()).claim(anyLong());

        candidates(2);
        given(files.usableBytes()).willReturn(OptionalLong.of(needed));
        now = Duration.ofHours(2).toNanos();
        service.tick();
        verify(store).claim(2);
    }

    @Test
    void stopsAMergeWhenTheRoomForTheOldOneIsGone() {
        unproven(unproven(4 * GB, null));
        service.tick();
        now = Duration.ofMinutes(10).toNanos();
        media.duringMerge = () -> given(files.usableBytes()).willReturn(OptionalLong.of(14 * GB));
        service.tick();
        verify(store).release(any());
        assertThat(events).doesNotContain("verify");
    }

    /** 이번 실행이 끄지 못한 병합도 남은 병합이다. 다음 녹화를 고르기 전에 다시 찾는다(RC-D065 (4)). */
    @Test
    void countsAMergeThatThisRunCouldNotStopBeforeStartingTheNextRecording() {
        candidates(1, 2);
        media.failMerge = Reason.TIMED_OUT;
        media.duringMerge = () -> unproven(unproven(4 * GB, null));
        service.tick();
        verify(store).fail(any(), eq(ProcessStage.MERGE), anyLong());
        verify(store, never()).claim(2);
    }

    @Test
    void doesNotStartWhenLeftoversCannotBeRead() {
        media.leftovers = null;
        service.tick();
        verify(store, never()).claim(anyLong());
    }

    @Test
    void looksForLeftoversEveryTenMinutesUnlessSomethingIsPending() {
        service.tick();
        service.tick();
        assertThat(media.sweeps).isEqualTo(1);
        now = Duration.ofMinutes(10).toNanos();
        media.leftovers = new Leftovers(List.of(), List.of(), true);
        service.tick();
        service.tick();
        assertThat(media.sweeps).isEqualTo(3);
    }

    @Test
    void deletesOnlyResultsThatTheDatabaseDoesNotUse() {
        String unused = "processed/" + HEX + "/unused.mp4";
        String used = "processed/" + HEX + "/used.mp4";
        String unclear = "processed/" + HEX + "/unclear.mp4";
        media.leftovers = new Leftovers(List.of(), List.of(unclear, used, unused), false);
        given(store.isUnusedResult(HEX, unused)).willReturn(true);
        given(store.isUnusedResult(HEX, unclear)).willThrow(new DataAccessResourceFailureException("test"));
        given(files.delete(any(), anyLong(), any())).willReturn(DeleteResult.DELETED);
        service.tick();
        verify(files).delete(unused, 100, MODIFIED);
        verify(files, times(1)).delete(any(), anyLong(), any());
    }

    @Test
    void stoppingReleasesTheJob() {
        candidates(1, 2);
        media.duringMerge = service::stop;
        service.tick();
        verify(store).release(any());
        verify(store, never()).claim(2);
        verify(store, never()).fail(any(), any(), anyLong());
    }

    @Test
    void aFailedReleaseIsOnlyLogged() {
        media.duringMerge = service::stop;
        willThrow(new DataAccessResourceFailureException("test")).given(store).release(any());
        service.tick();
        assertThat(events).endsWith("close");
    }
}
