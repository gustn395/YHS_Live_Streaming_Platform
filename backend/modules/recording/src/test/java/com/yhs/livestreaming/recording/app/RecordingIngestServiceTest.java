package com.yhs.livestreaming.recording.app;

import static com.yhs.livestreaming.recording.app.RecordingFixture.BOOT;
import static com.yhs.livestreaming.recording.app.RecordingFixture.PATH;
import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.recording.domain.BoundaryState;
import com.yhs.livestreaming.recording.domain.CloseEvidence;
import com.yhs.livestreaming.recording.domain.DurationSource;
import com.yhs.livestreaming.recording.domain.Inclusion;
import com.yhs.livestreaming.recording.domain.RecordingSegment;
import com.yhs.livestreaming.recording.domain.RecordingStatus;
import com.yhs.livestreaming.recording.domain.StopReason;
import java.time.Duration;
import java.time.Instant;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

/** 녹화 Hook 처리(RC-D026·RC-D027·RC-D030). RC-T002~RC-T006의 수집 규칙 몫이다. */
class RecordingIngestServiceTest {

    private final RecordingFixture f = new RecordingFixture();

    @Test
    void repeatedAndReorderedHooksMakeOneRecordingInFileOrder() {
        String first = f.writeFile(BOOT, 10);
        f.clock.advance(Duration.ofSeconds(100));
        String second = f.writeFile(BOOT.plusSeconds(90), 20);

        assertThat(f.created(second)).isEqualTo(HookResult.HANDLED);
        assertThat(f.created(first)).isEqualTo(HookResult.HANDLED);
        assertThat(f.created(second)).isEqualTo(HookResult.HANDLED);

        assertThat(f.recordings.rows).hasSize(1);
        assertThat(f.recording().isAdmitted()).isTrue();
        assertThat(f.recording().getOwnerId()).isEqualTo(20);
        assertThat(f.segments()).extracting(RecordingSegment::getRelativePath).containsExactly(first, second);
    }

    @Test
    void completeHookClosesTheSegmentEvenWhenItArrivesFirst() {
        String file = f.writeFile(BOOT, 10);

        assertThat(f.completed(file, "10.02001111")).isEqualTo(HookResult.HANDLED);
        assertThat(f.created(file)).isEqualTo(HookResult.HANDLED);

        RecordingSegment segment = f.segments().get(0);
        assertThat(segment.getCloseEvidence()).isEqualTo(CloseEvidence.HOOK);
        assertThat(segment.getDurationMs()).isEqualTo(10_020);
        assertThat(segment.getDurationSource()).isEqualTo(DurationSource.HOOK);
        assertThat(segment.getSizeBytes()).isEqualTo(10);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "abc", "NaN", "Infinity", "-1", "1e300", "999999"})
    void unusableHookDurationFallsBackToTheEstimate(String duration) {
        String file = f.writeFile(BOOT, 10);
        f.clock.advance(Duration.ofSeconds(7));
        f.files.put(file, 10, f.clock.instant());

        assertThat(f.completed(file, duration)).isEqualTo(HookResult.HANDLED);

        assertThat(f.segments().get(0).getDurationMs()).isEqualTo(7_000);
        assertThat(f.segments().get(0).getDurationSource()).isEqualTo(DurationSource.ESTIMATED);
    }

    @Test
    void waitsUntilTheBroadcastHasStarted() {
        f.broadcast(BroadcastState.READY);
        String file = f.writeFile(BOOT, 10);

        assertThat(f.created(file)).isEqualTo(HookResult.RETRY);
        assertThat(f.recordings.rows).isEmpty();
    }

    @Test
    void rejectsMalformedPathsAndLeavesUnmappedFilesAlone() {
        String file = f.writeFile(BOOT, 10);
        String other = f.writeFile("ffffffffffffffffffffffffffffffff", BOOT, 10);

        assertThat(f.ingest.segmentCreated("live/ffffffffffffffffffffffffffffffff", "/recordings/" + file))
                .isEqualTo(HookResult.INVALID);
        assertThat(f.created(other)).isEqualTo(HookResult.UNMAPPED);
        assertThat(f.recordings.rows).isEmpty();
        assertThat(f.files.content).containsKey(other);
    }

    @Test
    void asksToRetryWhenTheFileIsMissingOrUnreadable() {
        String file = f.writeFile(BOOT, 10);
        f.files.unreadable.add(file);
        assertThat(f.completed(file, "1")).isEqualTo(HookResult.RETRY);
        f.files.unreadable.clear();
        f.files.content.clear();
        assertThat(f.created(file)).isEqualTo(HookResult.RETRY);
        assertThat(f.recordings.rows).isEmpty();
    }

    @Test
    void refusesFilesOutsideTheRoot() {
        String file = f.writeFile(BOOT, 10);
        f.files.rejected.add(file);

        assertThat(f.created(file)).isEqualTo(HookResult.INVALID);
        assertThat(f.completed(file, "1")).isEqualTo(HookResult.INVALID);
        assertThat(f.recordings.rows).isEmpty();
    }

    @Test
    void fileStartedAfterTheBlockIsNotAdmitted() {
        f.blockAndList(19_999_999_999L);
        f.pass(Duration.ofSeconds(3));

        f.created(f.writeFile(f.mediaNow(), 10));

        assertThat(f.recording().isAdmitted()).isFalse();
        assertThat(f.recording().getStatus()).isEqualTo(RecordingStatus.UNAVAILABLE);
        assertThat(f.recording().getStopReason()).isEqualTo(StopReason.DISK_LOW);
        assertThat(f.recording().inclusionOf(f.segments().get(0))).isEqualTo(Inclusion.EXCESS);
    }

    @Test
    void lateHookOfAFileStartedBeforeTheBlockIsAnExistingRecording() {
        f.pass(Duration.ofSeconds(50));
        String file = f.writeFile(f.mediaNow(), 10);
        f.block(19_999_999_999L);

        f.created(file);

        assertThat(f.recording().isAdmitted()).isTrue();
        assertThat(f.recording().getStatus()).isEqualTo(RecordingStatus.RECORDING);
    }

    /** MediaMTX 시계가 앞서거나 뒤져도 실제 선후로 판정한다(RC-D035). */
    @ParameterizedTest
    @ValueSource(longs = {-120, -10, 10, 120})
    void clockSkewDoesNotChangeTheAdmission(long skewSeconds) {
        RecordingFixture existing = skewed(skewSeconds);
        String file = existing.writeFile(existing.mediaNow(), 10);
        existing.pass(Duration.ofSeconds(5));
        existing.files.usable = OptionalLong.of(19_999_999_999L);
        existing.disk.check();
        existing.created(file);
        assertThat(existing.recording().isAdmitted()).as("제한 5초 전에 시작").isTrue();

        RecordingFixture fresh = skewed(skewSeconds);
        fresh.blockAndList(19_999_999_999L);
        fresh.pass(Duration.ofSeconds(5));
        fresh.created(fresh.writeFile(fresh.mediaNow(), 10));
        assertThat(fresh.recording().getStatus()).as("제한 5초 뒤에 시작").isEqualTo(RecordingStatus.UNAVAILABLE);
    }

    private static RecordingFixture skewed(long seconds) {
        RecordingFixture fixture = new RecordingFixture();
        fixture.media.skew = Duration.ofSeconds(seconds);
        // fixture가 차이 0으로 한 번 쟀다. 그 시계가 찍었을 수 있는 시각이 지날 때까지 보낸다
        fixture.pass(Duration.ofSeconds(30 + Math.max(0, -seconds)));
        return fixture;
    }

    /** 제한 전에 시작한 파일의 Hook이 늦게 왔고 그 사이 MediaMTX 시계가 뒤로 갔다. 정상 파일을 초과 파일로 확정하지 않는다(RC-D035 (5)). */
    @Test
    void aClockSetBackDoesNotTurnAnEarlierFileIntoAnExcessFile() {
        f.pass(Duration.ofSeconds(60));
        String file = f.writeFile(f.mediaNow(), 10);
        f.pass(Duration.ofSeconds(5));
        f.files.usable = OptionalLong.of(1);
        f.disk.check();
        f.media.skew = Duration.ofSeconds(-20);
        f.pass(Duration.ofSeconds(20));

        f.created(file);

        assertThat(f.recording().isAdmitted()).isFalse();
        assertThat(f.recording().getStatus()).isEqualTo(RecordingStatus.RECORDING);
        assertThat(f.recording().getBoundaryState()).isEqualTo(BoundaryState.UNDETERMINED);
    }

    /** 오차 범위 안이거나 시계를 재지 못하면 녹화는 멈추고, 녹화 불가로 확정하지 않으며, 파일을 남긴다(RC-D035). */
    @ParameterizedTest
    @ValueSource(strings = {"제한 직후에 시작", "측정 실패"})
    void undecidableStartStopsTheRecordingButKeepsItsFiles(String cause) {
        f.block(1);
        if (cause.equals("측정 실패")) {
            f.pass(Duration.ofSeconds(5));
            f.media.dated = false;
            f.clock.advance(Duration.ofMillis(1));
        }
        String file = f.writeFile(f.mediaNow(), 10);
        f.created(file);

        assertThat(f.recording().getBoundaryState()).isEqualTo(BoundaryState.UNDETERMINED);
        assertThat(f.recording().getStatus()).isEqualTo(RecordingStatus.RECORDING);
        f.media.paths.put(PATH, MediaPath.publishing("c1", f.mediaNow(), MediaPath.VideoCodec.H264));
        f.tick();
        assertThat(f.media.stopped).contains(PATH);

        f.media.dated = true;
        f.media.paths.clear();
        f.broadcast(BroadcastState.ENDED);
        f.ticks(3);
        assertThat(f.media.stopped).as("중지를 유지한다").contains(PATH);
        f.ticks(9);
        assertThat(f.recording().isBoundaryForced()).as("증명하지 못한 채 끝낸다(RC-D061 (4))").isTrue();
        assertThat(f.recording().getStatus()).isEqualTo(RecordingStatus.UNAVAILABLE);
        assertThat(f.files.content).containsKey(file);
    }

    private void assertUndetermined(String file) {
        assertThat(f.recording().isAdmitted()).isFalse();
        assertThat(f.recording().getStatus()).isEqualTo(RecordingStatus.RECORDING);
        assertThat(f.recording().getBoundaryState()).isEqualTo(BoundaryState.UNDETERMINED);
        f.completed(file, "5");
        f.broadcast(BroadcastState.ENDED);
        f.ticks(10);
        assertThat(f.files.content).containsKey(file);
        assertThat(f.files.deleted).isEmpty();
    }

    /** 기동 전에 시계가 뒤로 가면 옛 파일의 시각이 제한 뒤로 보인다. 목록에 있던 파일이라 확정하지 않는다(RC-D035 (8)). */
    @Test
    void aClockSetBackBeforeTheBootDoesNotDeleteAnExistingFile() {
        String file = f.writeFile(f.mediaNow().plusSeconds(90), 10);
        f.files.usable = OptionalLong.of(1);
        f.disk.check();
        f.pass(Duration.ofSeconds(60));
        f.disk.check();
        f.pass(Duration.ofSeconds(60));

        f.created(file);

        assertUndetermined(file);
    }

    /** 목록이 모이기 전에는 첫 Part를 기다리던 기존 녹화의 파일일 수 있다. */
    @Test
    void filesSeenBeforeTheListIsTakenAreNotFinal() {
        f.block(1);
        f.pass(Duration.ofSeconds(50));
        f.disk.check();
        String file = f.writeFile(f.mediaNow(), 10);
        f.pass(Duration.ofSeconds(5));

        f.created(file);

        assertThat(f.files.fullListings).isZero();
        assertUndetermined(file);
    }

    /** 일부 폴더를 읽지 못한 목록은 빈 목록이 아니다. */
    @Test
    void anIncompleteListProvesNothing() {
        f.files.complete = false;
        f.blockAndList(1);
        f.pass(Duration.ofSeconds(5));
        String file = f.writeFile(f.mediaNow(), 10);

        f.created(file);

        assertThat(f.files.fullListings).isEqualTo(1);
        assertUndetermined(file);
    }

    /** 목록을 읽는 동안 온 Hook은 기다리지 않고 미확정으로 등록한다. */
    @Test
    void aHookDuringTheListingIsNotFinal() {
        f.block(1);
        f.pass(Duration.ofSeconds(60));
        String[] file = new String[1];
        f.files.onListAll = () -> {
            f.pass(Duration.ofSeconds(5));
            file[0] = f.writeFile(f.mediaNow(), 10);
            f.created(file[0]);
        };
        f.disk.check();

        assertUndetermined(file[0]);
    }

    /** 다시 제한되면 목록을 새로 모은다. 옛 목록에 없다는 것은 증거가 아니다. */
    @Test
    void aNewBlockDoesNotReuseTheOldList() {
        f.blockAndList(1);
        f.files.usable = OptionalLong.of(100_000_000_000L);
        for (int i = 0; i < 3; i++) {
            f.disk.check();
        }
        f.files.usable = OptionalLong.of(1);
        f.disk.check();
        f.pass(Duration.ofSeconds(10));
        String file = f.writeFile(f.mediaNow(), 10);

        f.created(file);

        assertThat(f.files.fullListings).isEqualTo(1);
        assertUndetermined(file);
    }

    /** 목록은 제한마다 한 번만 읽고, 실패했을 때만 다시 읽는다. */
    @Test
    void listsOncePerBlockAndRetriesOnlyAfterAFailure() {
        f.files.complete = false;
        f.blockAndList(1);
        f.files.complete = true;
        for (int i = 0; i < 3; i++) {
            f.pass(Duration.ofSeconds(10));
            f.disk.check();
        }
        assertThat(f.files.fullListings).isEqualTo(2);
    }

    @Test
    void anEarlierFileWithoutAHookAlsoProvesAnExistingRecording() {
        f.pass(Duration.ofSeconds(10));
        String missed = f.writeFile(f.mediaNow(), 10);
        f.block(19_999_999_999L);
        f.pass(Duration.ofSeconds(5));

        String now = f.writeFile(f.mediaNow(), 10);
        f.created(now);

        assertThat(f.recording().isAdmitted()).isTrue();
        assertThat(f.segments()).extracting(RecordingSegment::getRelativePath).containsExactly(missed, now);
    }

    @Test
    void missingRootStillStopsANewRecording() {
        f.files.readable = false;
        f.files.usable = OptionalLong.empty();
        for (int i = 0; i < 3; i++) {
            f.disk.check();
        }
        f.pass(Duration.ofSeconds(5));
        String file = f.writeFile(f.mediaNow(), 10);

        assertThat(f.created(file)).isEqualTo(HookResult.HANDLED);

        assertThat(f.recording().isAdmitted()).isFalse();
        assertThat(f.recording().getStopReason()).isEqualTo(StopReason.DISK_UNKNOWN);
    }

    /** 폴더를 읽지 못하면 앞선 파일이 있는지 모른다. 녹화는 멈추되 "담을 영상 없음"으로 확정하지 않는다(RC-D026 (6)). */
    @Test
    void unreadableFolderDoesNotProveThatANewRecordingHasNothingToKeep() {
        f.pass(Duration.ofSeconds(10));
        String earlier = f.writeFile(f.mediaNow(), 10);
        f.block(1);
        f.files.readable = false;
        f.pass(Duration.ofSeconds(5));

        f.created(f.writeFile(f.mediaNow(), 10));

        assertThat(f.recording().getStopReason()).isEqualTo(StopReason.DISK_LOW);
        assertThat(f.recording().getBoundaryState()).isEqualTo(BoundaryState.UNDETERMINED);
        assertThat(f.recording().getStatus()).isEqualTo(RecordingStatus.RECORDING);

        f.files.readable = true;
        f.broadcast(BroadcastState.ENDED);
        f.ticks(10);
        assertThat(f.segments()).hasSize(2);
        assertThat(f.files.content).containsKey(earlier);
        assertThat(f.files.deleted).isEmpty();
    }

    /** 허용 중에는 Hook마다 Control API를 부르지 않는다. */
    @Test
    void doesNotAskTheClockWhileNewRecordingsAreAllowed() {
        f.media.calls.clear();
        f.created(f.writeFile(BOOT, 10));
        assertThat(f.media.calls).isEmpty();
    }

    /** 첫 주기 검사보다 먼저 온 Hook은 그 자리에서 디스크를 잰다. 여유가 있는데 영구히 막지 않는다(RC-D030 (4)). */
    @Test
    void hookBeforeTheFirstInspectionMeasuresTheDisk() {
        RecordingDiskMonitor fresh = new RecordingDiskMonitor(f.files, f.properties, f.clock::nanos);
        assertThat(fresh.verdict().admissionBlock()).isNull();

        f.files.usable = OptionalLong.empty();
        RecordingDiskMonitor unknown = new RecordingDiskMonitor(f.files, f.properties, f.clock::nanos);
        assertThat(unknown.verdict().admissionBlock()).isEqualTo(StopReason.DISK_UNKNOWN);
    }

    @Test
    void lateFilesDoNotRevertAnUnavailableRecording() {
        f.blockAndList(1);
        f.pass(Duration.ofSeconds(5));
        f.created(f.writeFile(f.mediaNow(), 10));
        assertThat(f.recording().getStatus()).isEqualTo(RecordingStatus.UNAVAILABLE);
        f.files.usable = OptionalLong.of(100_000_000_000L);
        for (int i = 0; i < 3; i++) {
            f.disk.check();
        }
        Instant later = f.clock.instant().plusSeconds(30);

        f.created(f.writeFile(later, 10));

        assertThat(f.recording().getStatus()).isEqualTo(RecordingStatus.UNAVAILABLE);
        assertThat(f.segments()).hasSize(2);
        assertThat(f.recording().inclusionOf(f.segments().get(1))).isEqualTo(Inclusion.EXCESS);
    }

    @Test
    void lateHookAfterTheIngestFinishedReopensIt() {
        String first = f.writeFile(BOOT, 10);
        f.completed(first, "5");
        f.recording().finishIngest(f.clock.instant());

        assertThat(f.created(first)).isEqualTo(HookResult.HANDLED);
        assertThat(f.recording().getIngestFinishedAt()).isNotNull();

        f.created(f.writeFile(BOOT.plusSeconds(20), 10));
        assertThat(f.recording().getIngestFinishedAt()).isNull();
    }

    /** 재시작한 Backend는 이전에 잰 시계 차이를 모른다. 제한 전에 시작한 파일인지 가리지 못해 멈추되 남긴다(RC-D035 (4)·(5)). */
    @Test
    void aRestartForgetsTheMeasuredClock() {
        f.pass(Duration.ofSeconds(10));
        String file = f.writeFile(f.mediaNow(), 10);
        f.pass(Duration.ofSeconds(60));
        f.files.usable = OptionalLong.of(1_000_000_000L);
        f.restart();

        f.created(file);

        assertThat(f.recording().isAdmitted()).isFalse();
        assertThat(f.recording().getBoundaryState()).isEqualTo(BoundaryState.UNDETERMINED);
        assertThat(f.files.content).containsKey(file);
    }

    @Test
    void hookOfADeletedExcessFileIsHandledWithoutTheFile() {
        String file = f.writeFile(BOOT, 10);
        f.created(file);
        // 완료 Hook으로 마감하면 삭제 표식이 없어도 처리됨으로 답한다. 간접 마감이라야 표식의 효과가 드러난다
        RecordingSegment segment = f.segments().get(0);
        segment.close(CloseEvidence.INDIRECT, null, 10, f.clock.instant(), f.clock.instant());
        f.recordings.save(segment);
        f.files.content.clear();
        assertThat(f.completed(file, "5")).as("표식이 없으면 파일을 찾는다").isEqualTo(HookResult.RETRY);

        segment.markExcessDeleted(f.clock.instant());
        f.recordings.save(segment);

        assertThat(f.segments().get(0).getExcessDeletedAt()).isEqualTo(f.clock.instant());
        assertThat(f.completed(file, "5")).isEqualTo(HookResult.HANDLED);
        assertThat(f.created(file)).isEqualTo(HookResult.HANDLED);
        assertThat(f.segments().get(0).getCloseEvidence()).isEqualTo(CloseEvidence.INDIRECT);
    }

    @Test
    void registersTheEndedBroadcastsLastFile() {
        f.broadcast(BroadcastState.ENDED);

        assertThat(f.created(f.writeFile(PATH, BOOT, 10))).isEqualTo(HookResult.HANDLED);
        assertThat(f.segments()).hasSize(1);
    }

    /** 공개한 뒤에는 원본이 지워진다. 늦게 온 완료 Hook에 다시 보내라고 답하면 끝없이 되풀이된다(RC-D054). */
    @Test
    void aLateCompletionHookOfACleanedOriginalIsNotRetriedForever() {
        String file = f.writeFile(BOOT, 10);
        f.created(file);
        ReflectionTestUtils.setField(f.recording(), "status", RecordingStatus.PUBLISHED);
        ReflectionTestUtils.setField(f.recording(), "publishedAt", BOOT);
        f.files.content.remove(file);

        assertThat(f.completed(file, "10")).isEqualTo(HookResult.HANDLED);
        assertThat(f.recording().getStatus()).isEqualTo(RecordingStatus.PUBLISHED);
    }

    /** 공개한 뒤에 나타난 파일은 지우지 않으므로, 확인하지 못하면 다시 받아야 한다. */
    @Test
    void aLateFileAfterPublicationStillNeedsItsCompletion() {
        f.created(f.writeFile(BOOT, 10));
        ReflectionTestUtils.setField(f.recording(), "status", RecordingStatus.PUBLISHED);
        ReflectionTestUtils.setField(f.recording(), "publishedAt", BOOT);
        String late = f.writeFile(BOOT.plusSeconds(60), 10);
        f.created(late);
        f.files.content.remove(late);

        assertThat(f.completed(late, "10")).isEqualTo(HookResult.RETRY);
    }
}
