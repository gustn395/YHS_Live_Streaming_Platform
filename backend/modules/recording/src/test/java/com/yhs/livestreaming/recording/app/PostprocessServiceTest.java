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

import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import com.yhs.livestreaming.recording.app.PostprocessException.Reason;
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
import org.mockito.ArgumentCaptor;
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
    private final BroadcastQueryApi broadcasts = mock(BroadcastQueryApi.class);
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
        private List<Long> offsets = List.of(0L, 10_000_000L);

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
                    TrackScan track = new TrackScan(1, 0, 10_000_000, List.of(), List.of(), 0, 0);
                    return new FileScan(damage, List.of(new TrackFormat(MediaTrack.VIDEO, "h264", "")), track,
                            TrackScan.EMPTY);
                }

                @Override
                public void merge(List<Long> segmentIds, LongPredicate mustStop) throws PostprocessException {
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
        service = new PostprocessService(store, observations, media, files, activity, broadcasts, properties,
                () -> now, millis -> { });
        given(broadcasts.findStatus(anyLong())).willReturn(Optional.of(
                new BroadcastStatusView(1, 2, BroadcastState.ENDED, null, HEX)));
        given(files.usableBytes()).willReturn(OptionalLong.of(100 * GB));
        given(files.find(any())).willReturn(FileLookup.found(100, MODIFIED));
        given(store.confirm(any(), any())).willReturn(true);
        candidates(1);
    }

    private void candidates(long... ids) {
        List<Candidate> found = new ArrayList<>();
        for (long id : ids) {
            found.add(new Candidate(id, id));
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
    void skipsDeletedBroadcasts() {
        given(broadcasts.findStatus(1)).willReturn(Optional.empty());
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
        verify(store).fail(any(), eq(ProcessStage.INSPECT), anyLong());
        assertThat(events).doesNotContain("merge [1, 2]");
    }

    @Test
    void aFileThatChangedWhileMergingDiscardsTheResult() {
        media.duringMerge = () -> given(files.find(any())).willReturn(FileLookup.found(101, MODIFIED));
        service.tick();
        verify(store).fail(any(), eq(ProcessStage.VERIFY), anyLong());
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
