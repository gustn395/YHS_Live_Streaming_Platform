package com.yhs.livestreaming.recording.app;

import static com.yhs.livestreaming.recording.app.RecordingFixture.BOOT;
import static com.yhs.livestreaming.recording.app.RecordingFixture.BROADCAST;
import static com.yhs.livestreaming.recording.app.RecordingFixture.PATH;
import static com.yhs.livestreaming.recording.app.RecordingFixture.order;
import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.recording.app.MediaPath.VideoCodec;
import com.yhs.livestreaming.recording.domain.BoundaryState;
import com.yhs.livestreaming.recording.domain.CloseEvidence;
import com.yhs.livestreaming.recording.domain.RecordingSegment;
import com.yhs.livestreaming.recording.domain.RecordingStatus;
import com.yhs.livestreaming.recording.domain.StopReason;
import java.time.Duration;
import java.time.Instant;
import java.util.OptionalLong;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** 주기 검사: 한도·디스크·코덱·경계·마감·정리(RC-D025·RC-D030~RC-D034). RC-T005·RC-T009~RC-T012의 규칙 몫이다. */
class RecordingInspectionServiceTest {

    private final RecordingFixture f = new RecordingFixture(Duration.ofMinutes(10), 1_000);

    private void publishing(String connection, Instant since, VideoCodec codec) {
        f.media.paths.put(PATH, MediaPath.publishing(connection, since, codec));
    }

    /** 송출 중인 방송과 쓰는 중인 첫 파일. */
    private String live() {
        publishing("c1", BOOT, VideoCodec.H264);
        String file = f.writeFile(BOOT, 10);
        f.created(file);
        return file;
    }

    private void grow(String file, long size) {
        f.files.put(file, size, f.clock.instant());
    }

    private void end() {
        f.broadcast(BroadcastState.ENDED);
        f.media.paths.remove(PATH);
    }

    /** 중지를 확인한 뒤 60초가 지나 경계가 정해질 때까지 보낸다. */
    private void settle() {
        f.ticks(7);
    }

    // ---- 한도(RC-D024·RC-D031) ----

    @Test
    void countsClosedAndOpenFilesOnceAndSkipsTheOfflineGap() {
        String first = live();
        f.completed(first, "360");
        f.clock.advance(Duration.ofMinutes(60)); // 무송출 1시간
        Instant resumed = f.clock.instant();
        publishing("c2", resumed, VideoCodec.H264);
        String second = f.writeFile(resumed, 10);
        f.created(second);

        f.clock.advance(Duration.ofSeconds(229));
        grow(second, 20);
        f.tick();
        assertThat(f.recording().isStopRequested()).isFalse();

        f.clock.advance(Duration.ofSeconds(1));
        grow(second, 20);
        f.tick();

        assertThat(f.recording().getStopReason()).isEqualTo(StopReason.DURATION_LIMIT);
        assertThat(f.recording().getStopRequestedDurationMs()).isEqualTo(600_000);
        settle();
        assertThat(f.recording().getBoundaryOrder()).isEqualTo(order(resumed));
        assertThat(f.recording().getStatus()).isEqualTo(RecordingStatus.RECORDING);
        assertThat(f.media.stopped).contains(PATH);
    }

    @Test
    void stopsExactlyAtTheSizeLimit() {
        String file = live();
        grow(file, 999);
        f.tick();
        assertThat(f.recording().isStopRequested()).isFalse();

        grow(file, 1_000);
        f.tick();

        assertThat(f.recording().getStopReason()).isEqualTo(StopReason.SIZE_LIMIT);
        assertThat(f.recording().getStopRequestedBytes()).isEqualTo(1_000);
    }

    @Test
    void findsASplitFileWhoseHookWasLost() {
        String first = live();
        f.completed(first, "300");
        String second = f.writeFile(BOOT.plusSeconds(300), 10);

        f.tick();

        assertThat(f.segments()).extracting(RecordingSegment::getRelativePath).containsExactly(first, second);
    }

    // ---- 중지 적용과 재시도(RC-D025) ----

    @Test
    void keepsTheIntentAndRetriesUntilTheStopIsConfirmed() {
        f.media.stopResult = ControlResult.UNAVAILABLE;
        grow(live(), 1_000);
        f.tick();
        assertThat(f.recording().isStopRequested()).isTrue();
        assertThat(f.recording().getStopAppliedAt()).isNull();

        f.media.stopResult = ControlResult.DONE;
        f.tick();
        Instant applied = f.recording().getStopAppliedAt();
        assertThat(applied).isNotNull();

        f.media.stopped.clear(); // MediaMTX 재시작으로 설정이 사라짐
        f.tick();
        assertThat(f.media.stopped).contains(PATH);
        assertThat(f.recording().getStopAppliedAt()).isEqualTo(applied);
    }

    @Test
    void foreignPathSettingsAreNotReportedAsApplied() {
        f.media.stopResult = ControlResult.FOREIGN;
        grow(live(), 1_000);
        f.tick();

        assertThat(f.recording().getStopAppliedAt()).isNull();
    }

    @Test
    void removesTheStopOnlyAfterPublishingEndedAndFilesClosed() {
        String file = live();
        grow(file, 1_000);
        f.tick();
        settle();
        f.broadcast(BroadcastState.INTERRUPTED);
        f.media.paths.remove(PATH);
        f.completed(file, "20");
        f.tick();
        assertThat(f.media.count("remove")).as("재연결될 수 있다").isZero();

        f.broadcast(BroadcastState.ENDED);
        publishing("c1", BOOT, VideoCodec.H264);
        f.tick();
        assertThat(f.media.count("remove")).as("ENDED 커밋이 실제 송출 종료보다 먼저다").isZero();

        f.media.paths.put(PATH, MediaPath.of(MediaPath.State.UNAVAILABLE));
        f.tick();
        assertThat(f.media.count("remove")).as("조회 실패는 송출 종료가 아니다").isZero();

        f.media.paths.remove(PATH);
        f.media.removeResult = ControlResult.UNAVAILABLE;
        f.tick();
        assertThat(f.recording().getStopConfigRemovedAt()).isNull();
        f.media.removeResult = ControlResult.DONE;
        f.tick();
        assertThat(f.recording().getStopConfigRemovedAt()).isNotNull();
        assertThat(f.recordings.findOpen()).isEmpty();
    }

    /** 한도로 멈추고 파일까지 마감된 뒤 송출이 끊긴 방송. */
    private String stoppedAndDisconnected() {
        String file = live();
        grow(file, 1_000);
        f.tick();
        f.completed(file, "20");
        f.broadcast(BroadcastState.INTERRUPTED);
        f.media.paths.remove(PATH);
        f.ticks(8);
        return file;
    }

    /** 송출 없음 응답 → 재연결 → 종료 커밋. 옛 응답과 새 상태를 합쳐 판단하지 않는다(RC-D025 (5)). */
    @Test
    void anIdleAnswerFromBeforeTheReconnectionDoesNotRemoveTheStop() {
        stoppedAndDisconnected();
        f.media.onCall = () -> {
            f.media.onCall = () -> { };
            publishing("c2", f.clock.instant(), VideoCodec.H264);
            f.broadcast(BroadcastState.ENDED);
        };
        f.tick();
        assertThat(f.media.count("remove")).isZero();
        assertThat(f.media.stopped).contains(PATH);
        assertThat(f.recording().getIngestFinishedAt()).as("아직 송출 중이다").isNull();

        end();
        f.tick();
        assertThat(f.recording().getStopConfigRemovedAt()).isNotNull();
        assertThat(f.media.stopped).isEmpty();
    }

    /** 제거 직전에 다시 확인한다. 확인하지 못하면 설정을 남긴다. */
    @Test
    void theStopStaysWhenTheLastCheckBeforeTheRemovalIsNotIdle() {
        stoppedAndDisconnected();
        f.broadcast(BroadcastState.ENDED);
        for (MediaPath last : new MediaPath[] {MediaPath.of(MediaPath.State.UNAVAILABLE),
                MediaPath.of(MediaPath.State.UNKNOWN), MediaPath.publishing("c2", BOOT, VideoCodec.H264)}) {
            f.media.paths.remove(PATH);
            f.media.onCall = () -> {
                f.media.onCall = () -> { };
                f.media.paths.put(PATH, last);
            };
            f.tick();
            assertThat(f.media.count("remove")).as("%s", last.state()).isZero();
        }
        assertThat(f.recording().getStopConfigRemovedAt()).isNull();
    }

    /** 설정을 지운 뒤 늦은 송출의 파일이 나타나면 중지를 다시 걸고, 끝나면 다시 지운다. */
    @Test
    void aLateFileAfterTheRemovalAppliesTheStopAgain() {
        stoppedAndDisconnected();
        end();
        f.tick();
        assertThat(f.recording().getStopConfigRemovedAt()).isNotNull();

        Instant late = f.clock.instant();
        publishing("c2", late, VideoCodec.H264);
        String file = f.writeFile(late, 5);
        f.created(file);
        f.tick();
        assertThat(f.media.stopped).contains(PATH);
        assertThat(f.recording().getStopConfigRemovedAt()).isNull();

        f.completed(file, "1");
        end();
        f.ticks(2);
        assertThat(f.media.stopped).isEmpty();
        assertThat(f.recording().getStopConfigRemovedAt()).isNotNull();
        assertThat(f.recordings.findOpen()).isEmpty();
    }

    // ---- 디스크(RC-D030) ----

    @Test
    void lowDiskStopsRunningRecordingsAndKeepsTheOpenFile() {
        live();
        f.files.usable = OptionalLong.of(9_999_999_999L);
        f.tick();

        assertThat(f.recording().getStopReason()).isEqualTo(StopReason.DISK_LOW);
        settle();
        assertThat(f.recording().getBoundaryOrder()).isEqualTo(order(BOOT));
        f.files.usable = OptionalLong.of(100_000_000_000L);
        f.ticks(3);
        assertThat(f.media.stopped).as("회복돼도 다시 녹화하지 않는다").contains(PATH);
    }

    @Test
    void unreadableFolderLeavesTheBoundaryUndeterminedUntilItIsProven() {
        String file = live();
        f.files.readable = false;
        f.files.usable = OptionalLong.of(1);
        f.tick();
        assertThat(f.recording().getBoundaryState()).isEqualTo(BoundaryState.UNDETERMINED);
        assertThat(f.recording().getStatus()).isEqualTo(RecordingStatus.RECORDING);
        assertThat(f.media.stopped).contains(PATH);

        f.files.readable = true;
        grow(file, 11);
        f.tick();
        assertThat(f.recording().getBoundaryState()).as("늦게 만들어질 파일을 기다린다").isEqualTo(BoundaryState.UNDETERMINED);
        f.ticks(6);
        assertThat(f.recording().getBoundaryOrder()).isEqualTo(order(BOOT));
    }

    @Test
    void neverGuessesFromClocksWhenAnUnknownFileAppeared() {
        live();
        f.files.readable = false;
        f.files.usable = OptionalLong.of(1);
        f.tick();
        String unknown = f.writeFile(f.clock.instant().plusSeconds(60), 10); // 시각만 보면 분명히 초과다
        f.files.readable = true;
        f.completed(unknown, "5");
        end();
        f.ticks(10);

        assertThat(f.recording().getBoundaryState()).isEqualTo(BoundaryState.UNDETERMINED);
        assertThat(f.files.deleted).isEmpty();
        assertThat(f.recording().getIngestFinishedAt()).isNull();
        assertThat(f.media.stopped).contains(PATH);
    }

    @Test
    void hookDuringTheFolderReadStaysInsideTheBoundary() {
        live();
        Instant split = BOOT.plusSeconds(5);
        String next = f.writeFile(split, 10);
        f.files.content.remove(next);
        f.files.usable = OptionalLong.of(1);
        f.files.onList = () -> {
            f.files.onList = () -> { };
            f.files.put(next, 10, f.clock.instant());
            f.created(next);
        };
        f.tick();
        settle();

        assertThat(f.recording().getBoundaryOrder()).isEqualTo(order(split));
    }

    // ---- 코덱(RC-D032) ----

    @Test
    void unsupportedFirstConnectionMakesTheRecordingUnavailable() {
        String file = live();
        publishing("c1", BOOT, VideoCodec.UNSUPPORTED);
        f.tick();
        assertThat(f.recording().getStopReason()).as("의도는 바로 저장한다").isEqualTo(StopReason.UNSUPPORTED_CODEC);
        assertThat(f.recording().getStatus()).as("그 연결의 파일인지 아직 모른다").isEqualTo(RecordingStatus.RECORDING);
        assertThat(f.media.stopped).as("커지는지 보려면 아직 멈추지 않는다").isEmpty();
        growAndTick(file, 20);
        growAndTick(file, 30);

        assertThat(f.recording().getStatus()).isEqualTo(RecordingStatus.UNAVAILABLE);
        assertThat(f.media.stopped).contains(PATH);
    }

    @Test
    void unsupportedReconnectionKeepsEarlierFiles() {
        String first = live();
        f.tick();
        f.completed(first, "10");
        Instant again = f.clock.instant().plusSeconds(5);
        publishing("c2", again, VideoCodec.UNSUPPORTED);
        String second = f.writeFile(again, 10);
        f.created(second);
        f.tick();
        growAndTick(second, 20);
        growAndTick(second, 30);

        assertThat(f.recording().getStopReason()).isEqualTo(StopReason.UNSUPPORTED_CODEC);
        assertThat(f.recording().getStatus()).isEqualTo(RecordingStatus.RECORDING);
        assertThat(f.recording().getBoundaryOrder()).isEqualTo(order(BOOT));
    }

    @Test
    void undecidedCodecOrFailedLookupDecidesNothing() {
        live();
        publishing("c1", BOOT, VideoCodec.UNDETERMINED);
        f.tick();
        f.media.paths.put(PATH, MediaPath.of(MediaPath.State.UNKNOWN));
        f.tick();
        f.media.paths.put(PATH, MediaPath.of(MediaPath.State.UNAVAILABLE));
        f.tick();

        assertThat(f.recording().isStopRequested()).isFalse();
    }

    @Test
    void lateAnswerAboutAnOldConnectionIsIgnored() {
        live();
        publishing("c1", BOOT, VideoCodec.UNSUPPORTED);
        f.media.onCall = () -> publishing("c2", BOOT.plusSeconds(9), VideoCodec.H264);
        f.tick();

        assertThat(f.recording().isStopRequested()).isFalse();
    }

    @Test
    void codecStopIsNotFinalWhileTheFolderIsUnreadable() {
        String file = live();
        publishing("c1", BOOT, VideoCodec.UNSUPPORTED);
        f.files.readable = false;
        f.ticks(4);
        assertThat(f.media.stopped).as("확인하지 못해도 멈춘다").contains(PATH);
        f.files.readable = true;
        end();
        f.ticks(12);
        assertUndetermined(file);
    }

    private void growAndTick(String file, long size) {
        f.clock.advance(Duration.ofSeconds(5));
        grow(file, size);
        f.clock.advance(Duration.ofSeconds(5));
        f.inspection.tick();
    }

    private void assertUndetermined(String... files) {
        assertThat(f.recording().getStopReason()).isEqualTo(StopReason.UNSUPPORTED_CODEC);
        assertThat(f.recording().getBoundaryState()).isEqualTo(BoundaryState.UNDETERMINED);
        assertThat(f.recording().getStatus()).isEqualTo(RecordingStatus.RECORDING);
        assertThat(f.media.stopped).contains(PATH);
        assertThat(f.files.content).containsKeys(files);
        assertThat(f.files.deleted).isEmpty();
    }

    /** H264로 두 파일을 남긴 뒤 MediaMTX 시계가 5분 뒤로 가고 VP8로 재연결했다. 두 번째 파일의 시각이 새 연결보다 늦다. */
    private String[] reconnectedAfterTheClockWentBack() {
        String first = live();
        f.tick();
        f.completed(first, "10");
        String second = f.writeFile(f.clock.instant().plusSeconds(300), 10);
        publishing("c2", f.clock.instant().plusSeconds(300), VideoCodec.H264);
        f.created(second);
        f.tick();
        return new String[]{first, second};
    }

    /** 시각만 보면 정상 파일이 새 연결의 파일이다. 단일 경계로 가를 수 없어 모두 남긴다(RC-D035 (9)). */
    @Test
    void aClockSetBackBeforeAnUnsupportedReconnectionDeletesNothing() {
        String[] earlier = reconnectedAfterTheClockWentBack();
        f.completed(earlier[1], "5");
        publishing("c3", f.clock.instant(), VideoCodec.UNSUPPORTED);
        String third = f.writeFile(f.clock.instant().plusSeconds(1), 10);
        f.created(third);
        f.tick();
        growAndTick(third, 20);
        growAndTick(third, 30);
        growAndTick(third, 40);
        f.completed(third, "30");
        end();
        f.ticks(12);

        assertUndetermined(earlier[0], earlier[1], third);
    }

    /** 이전 연결의 파일은 계속 커져도 제외하지 않는다. */
    @Test
    void filesOfAVerifiedConnectionAreProtectedEvenWhileGrowing() {
        String[] earlier = reconnectedAfterTheClockWentBack();
        publishing("c3", f.clock.instant(), VideoCodec.UNSUPPORTED);
        f.tick();
        growAndTick(earlier[1], 20);
        growAndTick(earlier[1], 30);
        growAndTick(earlier[1], 40);

        assertUndetermined(earlier);
    }

    /** 닫을 때 마지막 Part를 쓰느라 한 번 커진 것은 새 연결의 증거가 아니다. */
    @Test
    void oneLateWriteDoesNotProveTheWriter() {
        String file = live();
        publishing("c2", BOOT.minusSeconds(60), VideoCodec.UNSUPPORTED);
        f.tick();
        growAndTick(file, 20);
        f.ticks(3);

        assertUndetermined(file);
    }

    /** 보는 사이 연결이 바뀌면 누가 썼는지 모른다. 중지는 유지한다. */
    @Test
    void aChangedConnectionEndsTheObservationWithoutAProof() {
        String file = live();
        publishing("c1", BOOT, VideoCodec.UNSUPPORTED);
        f.tick();
        growAndTick(file, 20);
        publishing("c2", BOOT.plusSeconds(15), VideoCodec.H264);
        growAndTick(file, 30);
        f.ticks(8);

        assertUndetermined(file);
    }

    /** 처음 읽은 크기만으로는 커지지 않았다고 할 수 없다. */
    @Test
    void aSingleReadDoesNotProveThatNothingWasWritten() {
        String file = live();
        f.files.readable = false;
        publishing("c2", BOOT.plusSeconds(60), VideoCodec.UNSUPPORTED);
        f.ticks(3);
        f.files.readable = true;
        f.ticks(8);

        assertUndetermined(file);
    }

    /** 한 번이라도 커졌으면 "쓰는 파일이 없다"고 하지 않는다. */
    @Test
    void aFileThatGrewOnceIsNotReportedAsUntouched() {
        String file = live();
        publishing("c2", BOOT.plusSeconds(60), VideoCodec.UNSUPPORTED);
        f.tick();
        growAndTick(file, 20);
        f.ticks(8);

        assertUndetermined(file);
    }

    /** Backend 시계가 앞으로 뛰어도 늦게 만들어질 파일을 기다리는 시간은 줄지 않는다. */
    @Test
    void aJumpOfTheBackendClockDoesNotShortenTheWaitForLateFiles() {
        f.files.readable = false;
        f.files.usable = OptionalLong.empty();
        f.ticks(3);
        publishing("c1", f.clock.instant().plusSeconds(1), VideoCodec.H264);
        f.inspection.watch(BROADCAST);
        f.tick();
        f.files.readable = true;
        f.clock.jump(Duration.ofMinutes(10));
        f.tick();

        assertThat(f.recording().getStatus()).isEqualTo(RecordingStatus.RECORDING);
        assertThat(f.recording().getBoundaryState()).isEqualTo(BoundaryState.UNDETERMINED);
    }

    /** 앞당긴 검사가 이어져도 짧은 간격의 변화를 여러 번으로 세지 않는다. */
    @Test
    void quickInspectionsDoNotCountAsSeparateObservations() {
        String file = live();
        publishing("c1", BOOT, VideoCodec.UNSUPPORTED);
        f.tick();
        for (int i = 1; i < 5; i++) {
            f.clock.advance(Duration.ofMillis(100));
            grow(file, 10 + i);
            f.inspection.inspect();
        }
        assertThat(f.recording().getBoundaryState()).isEqualTo(BoundaryState.UNDETERMINED);
    }

    /** 디스크가 위험하면 관찰하지 않고 바로 멈춘다. */
    @Test
    void lowDiskStopsAnUnsupportedStreamWithoutWaiting() {
        String file = live();
        publishing("c1", BOOT, VideoCodec.UNSUPPORTED);
        f.tick();
        f.files.usable = OptionalLong.of(1);
        growAndTick(file, 20);
        assertUndetermined(file);
    }

    // ---- 마감(RC-D033) ----

    @Test
    void closesWithoutAHookOnlyWithEvidenceAndThirtyStableSeconds() {
        live();
        f.ticks(10);
        assertThat(f.segments().get(0).isClosed()).as("송출 중에 멈춘 파일").isFalse();
        f.broadcast(BroadcastState.ENDED);
        f.media.paths.put(PATH, MediaPath.of(MediaPath.State.UNAVAILABLE));
        f.ticks(10);
        assertThat(f.segments().get(0).isClosed()).as("ENDED와 조회 실패").isFalse();

        end();
        f.tick();

        assertThat(f.segments().get(0).getCloseEvidence()).isEqualTo(CloseEvidence.INDIRECT);
    }

    @Test
    void needsThirtySecondsSinceTheLastChange() {
        String file = live();
        end();
        f.ticks(2);
        grow(file, 12);
        f.ticks(3);
        assertThat(f.segments().get(0).isClosed()).isFalse();
        f.tick();
        assertThat(f.segments().get(0).isClosed()).isTrue();
    }

    /** 정상 분할: 다음 파일이 커지고 있으면 앞 파일은 더 쓰이지 않는다. */
    @Test
    void theNextGrowingFileProvesThePreviousOneClosed() {
        live();
        String next = f.writeFile(BOOT.plusSeconds(5), 10);
        f.created(next);
        for (int i = 1; i <= 4; i++) {
            growAndTick(next, 10 + i);
        }

        assertThat(f.segments()).extracting(RecordingSegment::isClosed).containsExactly(true, false);
        assertThat(f.segments().get(0).getCloseEvidence()).isEqualTo(CloseEvidence.INDIRECT);
    }

    /** 시계가 뒤로 간 뒤 재연결하면 쓰는 중인 파일이 이름순으로 앞에 온다. 잠시 멈춰도 마감하지 않고 재개한 양을 센다(RC-D033 (1)). */
    @Test
    void aPausedFileNamedBeforeAnOlderOneStaysOpenAndKeepsCounting() {
        String older = live();
        f.tick();
        f.completed(older, "10");
        Instant back = BOOT.minusSeconds(120);
        publishing("c2", back, VideoCodec.H264);
        String current = f.writeFile(back, 10);
        f.created(current);
        f.ticks(5);
        assertThat(f.segments().get(0).getRelativePath()).isEqualTo(current);
        assertThat(f.segments().get(0).isClosed()).as("이름만 앞선 쓰는 중인 파일").isFalse();

        grow(current, 995);
        f.tick();

        assertThat(f.recording().getStopReason()).isEqualTo(StopReason.SIZE_LIMIT);
        assertThat(f.recording().getStopRequestedBytes()).isEqualTo(1_005);
    }

    /** 이전 연결의 파일이 닫히면서 한 번 커진 것은 새 파일이 끝났다는 증거가 아니다. */
    @Test
    void theLastWriteOfAnOlderFileDoesNotCloseTheCurrentOne() {
        String older = live();
        f.tick();
        String current = f.writeFile(BOOT.minusSeconds(120), 10);
        publishing("c2", BOOT.minusSeconds(120), VideoCodec.H264);
        f.created(current);
        f.inspection.inspect();
        grow(older, 11);
        f.ticks(6);

        assertThat(f.segments().get(0).getRelativePath()).isEqualTo(current);
        assertThat(f.segments().get(0).isClosed()).isFalse();
    }

    // ---- 초과 파일(RC-D034) ----

    private String excess() {
        grow(live(), 1_000);
        f.tick();
        settle();
        String extra = f.writeFile(f.clock.instant().plusSeconds(1), 7);
        f.created(extra);
        return extra;
    }

    @Test
    void deletesOnlyClosedExcessFiles() {
        String extra = excess();
        f.tick();
        assertThat(f.files.deleted).isEmpty();

        f.completed(extra, "1");
        f.tick();

        assertThat(f.files.deleted).containsExactly(extra);
        assertThat(f.segments().get(1).getExcessDeletedAt()).isNotNull();
        assertThat(f.files.content).hasSize(1);
    }

    @Test
    void changedExcessFileIsReopenedInsteadOfDeleted() {
        String extra = excess();
        f.completed(extra, "1");
        f.clock.advance(Duration.ofSeconds(1));
        grow(extra, 8);
        f.tick();

        assertThat(f.files.deleted).isEmpty();
        assertThat(f.segments().get(1).isClosed()).isFalse();
    }

    @Test
    void unreadableExcessFileIsNotMarkedDeletedButAMissingOneIs() {
        String extra = excess();
        f.completed(extra, "1");
        f.files.unreadable.add(extra);
        f.tick();
        assertThat(f.segments().get(1).getExcessDeletedAt()).isNull();

        f.files.unreadable.clear();
        f.files.content.remove(extra);
        f.tick();
        assertThat(f.segments().get(1).getExcessDeletedAt()).isNotNull();
    }

    // ---- 수집 완료 ----

    @Test
    void finishesOnlyAfterTheFolderHasNoUnregisteredFile() {
        String first = live();
        f.tick();
        f.completed(first, "10");
        f.broadcast(BroadcastState.INTERRUPTED);
        f.media.paths.remove(PATH);
        f.tick();
        assertThat(f.recording().getIngestFinishedAt()).as("재연결될 수 있다").isNull();

        String missed = f.writeFile(BOOT.plusSeconds(15), 5);
        end();
        f.files.readable = false;
        f.tick();
        assertThat(f.recording().getIngestFinishedAt()).as("폴더를 읽지 못함").isNull();

        f.files.readable = true;
        f.tick();
        assertThat(f.recording().getIngestFinishedAt()).isNull();
        assertThat(f.segments()).extracting(RecordingSegment::getRelativePath).containsExactly(first, missed);

        f.ticks(4);
        assertThat(f.recording().getIngestFinishedAt()).isNotNull();
        assertThat(f.recordings.findOpen()).isEmpty();
    }

    @Test
    void doesNotFinishWhileARegisteredFileIsGoneOrChanged() {
        String first = live();
        f.completed(first, "10");
        f.files.content.clear();
        end();
        f.ticks(5);
        assertThat(f.recording().getIngestFinishedAt()).isNull();

        grow(first, 11);
        f.tick();
        assertThat(f.segments().get(0).isClosed()).as("마감 뒤 바뀐 파일").isFalse();
        f.ticks(5);
        assertThat(f.recording().getIngestFinishedAt()).isNotNull();
    }

    // ---- Hook 유실(RC-T002) ----

    @Test
    void findsTheFileOfAStartedBroadcastWhenTheHookWasLost() {
        publishing("c1", BOOT, VideoCodec.H264);
        f.inspection.watch(BROADCAST);
        f.tick();
        assertThat(f.recordings.rows).as("파일이 없으면 녹화도 없다").isEmpty();

        f.writeFile(BOOT, 10);
        f.tick();
        assertThat(f.segments()).hasSize(1);
    }

    @Test
    void recordsTheReasonWhenAnUnsupportedCodecLeavesNoFile() {
        publishing("c1", BOOT, VideoCodec.UNSUPPORTED);
        f.inspection.watch(BROADCAST);
        f.tick();
        assertThat(f.recordings.rows).as("파일이 늦게 보일 수 있어 기다린다").isEmpty();
        f.ticks(2);

        assertThat(f.recording().getStatus()).isEqualTo(RecordingStatus.UNAVAILABLE);
        assertThat(f.recording().getStopReason()).isEqualTo(StopReason.UNSUPPORTED_CODEC);
        assertThat(f.media.stopped).contains(PATH);
    }

    @Test
    void stopsANewBroadcastWithoutAHookWhenTheRootIsMissing() {
        f.files.readable = false;
        f.files.usable = OptionalLong.empty();
        f.ticks(3);
        publishing("c1", f.clock.instant().plusSeconds(1), VideoCodec.H264);
        f.inspection.watch(BROADCAST);
        f.tick();

        assertThat(f.recording().getStopReason()).isEqualTo(StopReason.DISK_UNKNOWN);
        assertThat(f.media.stopped).contains(PATH);
        assertThat(f.recording().getBoundaryState()).as("앞선 파일이 있는지 모른다").isEqualTo(BoundaryState.UNDETERMINED);

        f.files.readable = true;
        f.tick();
        assertThat(f.recording().getStatus()).as("늦게 만들어질 파일을 기다린다").isEqualTo(RecordingStatus.RECORDING);
        f.ticks(6);
        assertThat(f.recording().getStatus()).as("폴더가 비어 있음을 확인했다").isEqualTo(RecordingStatus.UNAVAILABLE);
    }

    @Test
    void unsupportedCodecIsNotFinalWhileTheFolderIsUnreadable() {
        String earlier = f.writeFile(BOOT, 10);
        publishing("c2", BOOT.plusSeconds(60), VideoCodec.UNSUPPORTED);
        f.files.readable = false;
        f.inspection.watch(BROADCAST);
        f.tick();
        assertThat(f.recordings.rows).isEmpty();

        f.files.readable = true;
        f.ticks(4);
        assertThat(f.recording().getStatus()).isEqualTo(RecordingStatus.RECORDING);
        assertThat(f.recording().getBoundaryOrder()).isEqualTo(order(BOOT));
        assertThat(f.files.content).containsKey(earlier);
    }

    @Test
    void keepsLookingForFilesOfAnEndedBroadcastUntilTheFolderIsRead() {
        f.writeFile(BOOT, 10);
        f.files.readable = false;
        f.inspection.watch(BROADCAST);
        end();
        f.tick();
        f.files.readable = true;
        f.tick();

        assertThat(f.segments()).hasSize(1);
    }

    /** 녹화가 없을 때도 매 회차 시계 차이를 잰다. 그래야 제한이 시작된 직후에도 앞뒤를 가릴 수 있다(RC-D035). */
    @Test
    void measuresTheClockEveryRoundEvenWithoutRecordings() {
        f.media.calls.clear();
        f.ticks(3);
        assertThat(f.media.count("clock")).isEqualTo(3);

        live();
        f.media.calls.clear();
        f.tick();
        assertThat(f.media.count("clock")).as("다른 응답이 있으면 따로 부르지 않는다").isZero();
    }

    // ---- 격리와 시간 예산 ----

    private static String path(int number) {
        return String.format("%032x", number);
    }

    private void broadcasts(int count) {
        for (int i = 1; i <= count; i++) {
            f.broadcast(100 + i, path(i), BroadcastState.LIVE);
            f.media.paths.put(path(i), MediaPath.publishing("c" + i, BOOT, VideoCodec.H264));
            f.created(f.writeFile(path(i), BOOT, 10));
        }
    }

    @Test
    void oneFailingBroadcastDoesNotStopTheOthers() {
        broadcasts(3);
        f.files.put("live/" + path(3) + "/2026-12-27_09-00-00-000000_Z.mp4", 1_000, f.clock.instant());
        f.media.onCall = () -> {
            if (f.media.calls.get(f.media.calls.size() - 1).equals("find " + path(1))) {
                throw new IllegalStateException("boom");
            }
        };
        f.tick();

        assertThat(f.media.stopped).containsExactly(path(3));
    }

    @Test
    void repeatedOutagesDoNotCallMediaMtxForEveryBroadcast() {
        broadcasts(20);
        f.media.paths.replaceAll((path, value) -> MediaPath.of(MediaPath.State.UNAVAILABLE));
        f.media.calls.clear();
        f.tick();

        assertThat(f.media.calls).hasSize(3);
    }

    @Test
    void slowAnswersAreCutByTheBudgetAndContinuedNextTime() {
        broadcasts(20);
        f.media.calls.clear();
        f.media.onCall = () -> f.clock.advance(Duration.ofSeconds(2));
        f.tick();
        long first = f.media.calls.stream().distinct().count();
        assertThat(first).isLessThanOrEqualTo(6);

        f.ticks(4);
        assertThat(f.media.calls.stream().distinct().count()).as("뒤로 밀린 방송도 차례가 온다").isEqualTo(20);
    }

    @Test
    void savesEveryStopIntentBeforeCallingMediaMtx() {
        broadcasts(5);
        f.files.usable = OptionalLong.of(1);
        f.media.onCall = () -> assertThat(f.recordings.rows.values()).allMatch(row -> row.isStopRequested());
        f.tick();

        assertThat(f.media.stopped).hasSize(5);
    }

    /** 파일이 없는 방송을 감시 대상으로 둔다. */
    private void watchedWithoutFiles(int count) {
        for (int i = 1; i <= count; i++) {
            f.broadcast(100 + i, path(i), BroadcastState.LIVE);
            f.media.paths.put(path(i), MediaPath.publishing("c" + i, BOOT, VideoCodec.H264));
            f.inspection.watch(100 + i);
        }
    }

    /** 탐색이 회차마다 시간을 다 써도 저장된 중지 요청은 보낸다. */
    @Test
    void lookingForMissedFilesDoesNotDelayASavedStop() {
        String file = live();
        watchedWithoutFiles(20);
        f.media.onCall = () -> f.clock.advance(Duration.ofSeconds(2));
        grow(file, 1_000);
        f.ticks(2);

        assertThat(f.media.stopped).contains(PATH);
    }

    @Test
    void everyWatchedBroadcastGetsItsTurn() {
        watchedWithoutFiles(12);
        f.media.calls.clear();
        f.media.onCall = () -> f.clock.advance(Duration.ofSeconds(2));
        f.ticks(12);

        assertThat(f.media.calls.stream().filter(call -> call.startsWith("find")).distinct()).hasSize(12);
    }

    /** 응답하지 않는 중지 요청이 이어져도 다른 방송의 중지와 일반 검사, 감시 대상은 차례가 온다. */
    @Test
    void stopsThatKeepFailingDoNotStarveTheOthers() {
        broadcasts(12);
        for (int i = 1; i <= 8; i++) {
            f.files.put("live/" + path(i) + "/2026-12-27_09-00-00-000000_Z.mp4", 1_000, f.clock.instant());
            if (i < 8) {
                f.media.paths.put(path(i), MediaPath.of(MediaPath.State.UNAVAILABLE));
                f.media.stopResults.put(path(i), ControlResult.UNAVAILABLE);
            }
        }
        f.broadcast(200, path(99), BroadcastState.LIVE);
        f.inspection.watch(200);
        f.media.calls.clear();
        f.media.onCall = () -> f.clock.advance(Duration.ofSeconds(2));
        f.ticks(10);

        assertThat(f.media.stopped).containsExactly(path(8));
        assertThat(f.media.calls).contains("find " + path(9), "find " + path(10), "find " + path(11),
                "find " + path(12), "find " + path(99));
    }

    /** 모든 응답이 1초 걸리고 탐색·일반 검사·실패하는 중지가 밀려 있어도 30초 안에 멈춘다(RC-D031 (2)). */
    @Test
    void aSlowMediaMtxStillGetsTheStopWithinThirtySeconds() {
        broadcasts(30);
        for (int i = 100; i < 120; i++) {
            f.broadcast(1_000 + i, path(i), BroadcastState.LIVE);
            f.media.paths.put(path(i), MediaPath.publishing("w" + i, BOOT, VideoCodec.H264));
            f.inspection.watch(1_000 + i);
        }
        String file = "live/" + path(30) + "/2026-12-27_09-00-00-000000_Z.mp4";
        Instant[] crossed = new Instant[1];
        f.media.onCall = () -> {
            f.clock.advance(Duration.ofSeconds(1));
            if (crossed[0] == null) { // 그 회차의 한도 판정이 끝난 직후에 한도를 넘는다
                crossed[0] = f.clock.instant();
                f.files.put(file, 1_000, f.clock.instant());
            }
        };
        while (!f.media.stopped.contains(path(30))) {
            f.tick();
            assertThat(f.clock.instant()).isBefore(crossed[0].plusSeconds(60));
        }

        Instant stoppedAt = f.recordings.findByBroadcastId(130).orElseThrow().getStopAppliedAt();
        assertThat(Duration.between(crossed[0], stoppedAt)).isLessThanOrEqualTo(Duration.ofSeconds(30));
    }

    /** 쓰는 중에 시계가 뒤로 가면 그 파일의 길이를 모른다. 파일이 끝날 때(최대 1시간 구간) 완료 Hook의 길이로 바로잡힌다(RC-D033 (4)). */
    @Test
    void theTimeLimitWaitsForTheFileWhoseClockWentBack() {
        String file = live();
        f.clock.advance(Duration.ofMinutes(20));
        f.files.put(file, 20, BOOT.minusSeconds(1));
        f.tick();
        assertThat(f.recording().isStopRequested()).isFalse();

        f.completed(file, "1210");
        f.ticks(2);
        assertThat(f.recording().getStopReason()).isEqualTo(StopReason.DURATION_LIMIT);
        assertThat(f.recording().getStopRequestedDurationMs()).isEqualTo(1_210_000);
    }

    /** 다른 방송의 중지가 시간을 다 써서 부르지 못한 확인은 코덱 관찰 횟수로 세지 않는다. */
    @Test
    void skippedCallsDoNotUseUpTheCodecObservation() {
        String file = live();
        publishing("c1", BOOT, VideoCodec.UNSUPPORTED);
        f.tick();
        for (int i = 1; i <= 6; i++) { // 응답하지 않는 중지 요청들
            f.broadcast(100 + i, path(i), BroadcastState.LIVE);
            f.media.paths.put(path(i), MediaPath.of(MediaPath.State.UNAVAILABLE));
            f.media.stopResults.put(path(i), ControlResult.UNAVAILABLE);
            f.created(f.writeFile(path(i), BOOT, 1_000));
        }
        for (int i = 2; i < 14; i++) {
            growAndTick(file, 10L * i);
        }

        assertThat(f.recording().getStatus()).isEqualTo(RecordingStatus.UNAVAILABLE);
        assertThat(f.media.stopped).contains(PATH);
    }

    /**
     * 한도에 닿은 뒤 구간이 나뉘어 중지를 미루는 때와 느린 응답이 겹쳐도 30초 안에 멈춘다(RC-D031 (2), RC-D036 (6)). 한도 판정 직후에 한도를
     * 넘고, splitAfter 뒤에 파일이 닫히고, 1초 뒤 다음 파일이 Hook 없이 생긴다. slowAfter 뒤부터 응답이 느려진다.
     */
    @ParameterizedTest(name = "방송 {0}개, 응답 {1}ms, {2}초 뒤 분할, {3}초 뒤부터 느려짐")
    @MethodSource("splitsAndLatencies")
    void aDelayedStopStillComesWithinThirtySeconds(int others, long latency, int splitAfter, int slowAfter) {
        broadcasts(others + 1);
        String directory = "live/" + path(others + 1) + "/";
        String file = directory + "2026-12-27_09-00-00-000000_Z.mp4";
        f.tick();
        f.files.put(file, 1_000, f.clock.instant());
        Instant crossed = f.clock.instant();
        long[] events = {splitAfter * 1_000L, splitAfter * 1_000L + 1_000};
        boolean[] done = new boolean[2];
        Runnable happen = () -> {
            long passed = Duration.between(crossed, f.clock.instant()).toMillis();
            if (!done[0] && passed >= events[0]) {
                done[0] = true;
                f.completed(file, "10");
            }
            if (!done[1] && passed >= events[1]) {
                done[1] = true;
                f.writeFile(path(others + 1), crossed.plusMillis(events[0]), 10);
            }
        };
        f.media.onCall = () -> {
            if (Duration.between(crossed, f.clock.instant()).toSeconds() >= slowAfter) {
                f.clock.advance(Duration.ofMillis(latency));
            }
            happen.run();
        };
        while (!f.media.stopped.contains(path(others + 1))) {
            for (int i = 0; i < 10; i++) {
                f.clock.advance(Duration.ofSeconds(1));
                happen.run();
            }
            f.inspection.tick();
            assertThat(f.clock.instant()).isBefore(crossed.plusSeconds(90));
        }

        Instant stoppedAt = f.recordings.findByBroadcastId(101 + others).orElseThrow().getStopAppliedAt();
        assertThat(Duration.between(crossed, stoppedAt)).isLessThanOrEqualTo(Duration.ofSeconds(30));
    }

    static Stream<Arguments> splitsAndLatencies() {
        return Stream.of(0, 4, 49).flatMap(others -> Stream.of(0L, 200L, 500L, 1_000L)
                .flatMap(latency -> Stream.of(1, 5, 9, 10, 15).flatMap(split -> Stream.of(0, 10, 20)
                        .map(slow -> Arguments.of(others, latency, split, slow)))));
    }
}
