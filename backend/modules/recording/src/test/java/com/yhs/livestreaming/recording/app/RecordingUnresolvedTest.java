package com.yhs.livestreaming.recording.app;

import static com.yhs.livestreaming.recording.app.RecordingFixture.BOOT;
import static com.yhs.livestreaming.recording.app.RecordingFixture.PATH;
import static com.yhs.livestreaming.recording.app.RecordingFixture.order;
import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.recording.app.MediaPath.VideoCodec;
import com.yhs.livestreaming.recording.app.RecordingStore.Usage;
import com.yhs.livestreaming.recording.domain.ProcessStage;
import com.yhs.livestreaming.recording.domain.Boundary;
import com.yhs.livestreaming.recording.domain.BoundaryState;
import com.yhs.livestreaming.recording.domain.HoldReason;
import com.yhs.livestreaming.recording.domain.Inclusion;
import com.yhs.livestreaming.recording.domain.RecordingStatus;
import com.yhs.livestreaming.recording.domain.StopReason;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

/** 끝난 방송에서 끝내 풀리지 않는 경계와 사라진 원본(RC-T071·RC-T072, RC-D060·RC-D061). */
class RecordingUnresolvedTest {

    private static final int DAY = 24 * 360;

    private final RecordingFixture f = new RecordingFixture(Duration.ofMinutes(10), 1_000);

    private String live(Instant since) {
        f.media.paths.put(PATH, MediaPath.publishing("c1", since, VideoCodec.H264));
        String file = f.writeFile(since, 10);
        f.created(file);
        return file;
    }

    private void end() {
        f.broadcast(BroadcastState.ENDED);
        f.media.paths.remove(PATH);
    }

    /** 중지를 저장한 뒤 폴더에서 처음 본 파일이 있어 언제 시작했는지 증명할 수 없다. */
    private String[] ambiguous() {
        String certain = live(BOOT);
        f.files.put(certain, 1_000, f.clock.instant());
        f.tick();
        assertThat(f.recording().isStopRequested()).isTrue();
        return new String[] {certain, f.writeFile(BOOT.plusSeconds(11), 10)};
    }

    private Inclusion inclusionOf(String file) {
        return f.segments().stream().filter(segment -> segment.getRelativePath().equals(file))
                .map(f.recording()::inclusionOf).findFirst().orElseThrow();
    }

    // ---- 경계(RC-T072) ----

    @Test
    void anEndedBroadcastKeepsOnlyTheFilesRegisteredBeforeTheStop() {
        String[] files = ambiguous();
        end();
        f.ticks(12);

        assertThat(f.recording().getBoundaryOrder()).isEqualTo(order(BOOT));
        assertThat(f.recording().isBoundaryForced()).isTrue();
        assertThat(inclusionOf(files[0])).isEqualTo(Inclusion.INCLUDED);
        assertThat(inclusionOf(files[1])).as("초과라고 증명하지 못했다").isEqualTo(Inclusion.UNKNOWN);
        assertThat(f.recording().getIngestFinishedAt()).isNotNull();
        assertThat(f.recordings.findOpen()).isEmpty();
        assertThat(f.files.deleted).isEmpty();
    }

    @Test
    void nothingIsForcedWhileTheBroadcastIsLiveOrTheFolderIsUnreadable() {
        ambiguous();
        f.ticks(60);
        assertThat(f.recording().getBoundaryState()).isEqualTo(BoundaryState.UNDETERMINED);

        end();
        f.files.readable = false;
        f.ticks(60);
        assertThat(f.recording().getBoundaryState()).isEqualTo(BoundaryState.UNDETERMINED);
    }

    @Test
    void theWaitForLateFilesStartsAgainAfterARestart() {
        ambiguous();
        end();
        f.restart();
        f.ticks(6);
        assertThat(f.recording().getBoundaryState()).isEqualTo(BoundaryState.UNDETERMINED);
        f.ticks(2);
        assertThat(f.recording().isBoundaryForced()).isTrue();
    }

    @Test
    void anAllowedRecordingWithoutACertainFileIsWithheldWithItsFiles() {
        f.store.register(f.broadcasts.get(PATH), Admission.allowed(), List.of());
        f.store.requestStop(f.recording().getId(), StopReason.DISK_LOW, FolderListing.unreadable(), new Usage(0, 0));
        String file = f.writeFile(BOOT, 10);
        end();
        f.ticks(12);

        assertThat(f.recording().getStatus()).isEqualTo(RecordingStatus.WITHHELD);
        assertThat(f.recording().getHoldReason()).isEqualTo(HoldReason.BOUNDARY_UNKNOWN);
        assertThat(f.recordings.findOpen()).isEmpty();
        assertThat(f.media.stopped).isEmpty();
        assertThat(f.files.content).containsKey(file);
    }

    @Test
    void aRejectedRecordingStaysUnavailableAndKeepsItsFiles() {
        f.store.register(f.broadcasts.get(PATH), new Admission(StopReason.DISK_LOW, Boundary.undetermined()),
                List.of());
        String file = f.writeFile(BOOT, 10);
        end();
        f.ticks(12);

        assertThat(f.recording().getStatus()).isEqualTo(RecordingStatus.UNAVAILABLE);
        assertThat(f.recording().getStopReason()).isEqualTo(StopReason.DISK_LOW);
        assertThat(inclusionOf(file)).isEqualTo(Inclusion.UNKNOWN);
        assertThat(f.recordings.findOpen()).isEmpty();
        assertThat(f.files.deleted).isEmpty();
    }

    /** 처리한 뒤 늦게 온 파일도 초과라고 증명할 수 없으면 결과를 바꾸지도, 지우지도 않는다. */
    @Test
    void aLateFileOfAForcedBoundaryChangesNothing() {
        ambiguous();
        end();
        f.ticks(12);
        f.recording().startProcessing("t", f.clock.instant());
        f.recording().completeProcessing("t");

        String late = f.writeFile(BOOT.plusSeconds(12), 10);
        f.completed(late, "3");
        f.ticks(6);

        assertThat(f.recording().getStatus()).isEqualTo(RecordingStatus.PROCESSED);
        assertThat(f.files.content).containsKey(late);
    }

    // ---- 사라진 원본(RC-T071) ----

    private String[] endedWithTwoFiles() {
        String first = live(BOOT);
        f.completed(first, "5");
        String second = live(BOOT.plusSeconds(6));
        f.completed(second, "5");
        end();
        return new String[] {first, second};
    }

    @Test
    void aSourceMissingForADayIsWithheldAndTheRestIsKept() {
        String[] files = endedWithTwoFiles();
        f.files.content.remove(files[0]);
        f.ticks(DAY - 10);
        assertThat(f.recording().getIngestFinishedAt()).isNull();
        f.ticks(20);

        assertThat(f.recording().getStatus()).isEqualTo(RecordingStatus.WITHHELD);
        assertThat(f.recording().getHoldReason()).isEqualTo(HoldReason.LOST);
        assertThat(f.files.content).containsKey(files[1]);
        assertThat(f.recordings.findOpen()).isEmpty();
    }

    @Test
    void unreadableTimeIsNotCountedAndReturnedFilesStartOver() {
        String[] files = endedWithTwoFiles();
        FileLookup source = f.files.content.remove(files[0]);
        f.ticks(DAY / 2);
        f.files.readable = false;
        f.ticks(DAY);
        f.files.readable = true;
        f.ticks(DAY / 4);
        assertThat(f.recording().getIngestFinishedAt()).as("18시간만 확인했다").isNull();

        f.files.content.put(files[0], source);
        f.tick();
        assertThat(f.recording().getIngestFinishedAt()).isNotNull();
        assertThat(f.recording().getSourceMissingMs()).isZero();
    }

    /** Backend가 멈춘 동안은 확인하지 않은 시간이다. 이미 센 시간은 DB에 남는다. */
    @Test
    void downtimeIsNotCountedButTheCountSurvivesARestart() {
        String[] files = endedWithTwoFiles();
        f.files.content.remove(files[0]);
        f.ticks(DAY / 2);
        f.clock.advance(Duration.ofDays(3));
        f.restart();
        f.ticks(DAY / 4);
        assertThat(f.recording().getIngestFinishedAt()).isNull();
        f.ticks(DAY / 4 + 20);
        assertThat(f.recording().getStatus()).isEqualTo(RecordingStatus.WITHHELD);
    }

    /** 경계가 정해진 뒤 첫 파일만 담는 녹화. 돌려주는 것은 아직 마감하지 않은 초과 파일이다. */
    private String withOpenExcess() {
        String certain = live(BOOT);
        f.files.put(certain, 1_000, f.clock.instant());
        f.ticks(12);
        assertThat(f.recording().getBoundaryState()).isEqualTo(BoundaryState.DETERMINED);
        String excess = f.writeFile(f.clock.instant(), 10);
        f.created(excess);
        assertThat(inclusionOf(excess)).isEqualTo(Inclusion.EXCESS);
        return excess;
    }

    @Test
    void anExcessFileThatDisappearedDoesNotHoldTheRecordingForever() {
        f.files.content.remove(withOpenExcess());
        end();
        f.ticks(DAY + 30);

        assertThat(f.recording().getIngestFinishedAt()).isNotNull();
        assertThat(f.recording().getStopConfigRemovedAt()).isNotNull();
        assertThat(f.recordings.findOpen()).isEmpty();
    }

    /** 병합하지 않는 파일은 입력이 아니다. 놓은 뒤 수집이 끝난 채 기다리는 동안에도 같다(RC-D059 (3)). */
    @Test
    void aLateExcessFileDoesNotStartTheFailureCountAgain() {
        withOpenExcess();
        end();
        f.ticks(12);
        Instant now = f.clock.instant();
        assertThat(f.recording().startProcessing("a", now)).isTrue();
        f.recording().failProcessing("a", ProcessStage.MERGE, 5, now);
        assertThat(f.recording().startProcessing("b", now.plus(Duration.ofMinutes(10)))).isTrue();
        f.recording().releaseProcessing("b");

        f.completed(f.writeFile(now, 10), "3");
        assertThat(f.recording().getFailureCount()).isEqualTo(1);
    }

    @Test
    void aSourceThatReturnedAndDisappearedAgainIsMissingForANewDay() {
        String[] files = endedWithTwoFiles();
        FileLookup source = f.files.content.remove(files[0]);
        f.ticks(DAY + 10);
        assertThat(f.recording().getStatus()).isEqualTo(RecordingStatus.WITHHELD);
        f.files.content.put(files[0], source);
        f.store.reopenReturned(f.recording().getId(), f.files.list(PATH));
        f.files.content.remove(files[0]);
        f.ticks(DAY / 2);
        assertThat(f.recording().getStatus()).isEqualTo(RecordingStatus.RECORDING);
    }

    /** 병합하지 않을 파일이 없어진 것은 유실이 아니다. */
    @Test
    void aMissingFileThatIsNotMergedDoesNotWithholdTheRest() {
        String[] files = ambiguous();
        f.tick();
        end();
        f.files.content.remove(files[1]);
        f.ticks(DAY + 30);

        assertThat(f.recording().getStatus()).isEqualTo(RecordingStatus.RECORDING);
        assertThat(f.recording().getIngestFinishedAt()).isNotNull();
        assertThat(f.recordings.findOpen()).isEmpty();
    }
}
