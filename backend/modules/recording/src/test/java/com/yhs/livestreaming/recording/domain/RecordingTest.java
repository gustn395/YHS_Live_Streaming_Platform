package com.yhs.livestreaming.recording.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import org.junit.jupiter.api.Test;

/** 녹화의 중지·경계·수집 완료 규칙(RC-D026·RC-D034). RC-T010~RC-T012의 상태 규칙 몫이다. */
class RecordingTest {

    private static final String PATH = "0123456789abcdef0123456789abcdef";
    private static final Instant T0 = Instant.parse("2026-12-27T09:00:00.123456789Z");
    private static final Instant T0_MICROS = Instant.parse("2026-12-27T09:00:00.123456Z");

    private final Recording recording = Recording.start(1, 20, PATH);

    private static RecordingSegment segment(long order, boolean registeredAfterStop) {
        return RecordingSegment.open(1, new RecordingFile(PATH, "live/" + PATH + "/" + order, order, T0),
                registeredAfterStop, false);
    }

    @Test
    void startsAdmittedWithEveryFileIncluded() {
        assertThat(recording.getStatus()).isEqualTo(RecordingStatus.RECORDING);
        assertThat(recording.isAdmitted()).isTrue();
        assertThat(recording.isStopRequested()).isFalse();
        assertThat(recording.getBoundaryState()).isEqualTo(BoundaryState.NOT_REQUESTED);
        assertThat(recording.inclusionOf(segment(Long.MAX_VALUE, false))).isEqualTo(Inclusion.INCLUDED);
    }

    @Test
    void rejectedRecordingIsUnavailableAndIncludesNothing() {
        Recording rejected = Recording.rejected(1, 20, PATH, StopReason.DISK_LOW, Boundary.none(), T0);

        assertThat(rejected.isAdmitted()).isFalse();
        assertThat(rejected.getStatus()).isEqualTo(RecordingStatus.UNAVAILABLE);
        assertThat(rejected.getStopReason()).isEqualTo(StopReason.DISK_LOW);
        assertThat(rejected.getStopRequestedAt()).isEqualTo(T0_MICROS);
        assertThat(rejected.inclusionOf(segment(1, false))).isEqualTo(Inclusion.EXCESS);
    }

    @Test
    void onlyDiskReasonsCanRejectANewRecording() {
        assertThatThrownBy(() -> Recording.rejected(1, 20, PATH, StopReason.SIZE_LIMIT, Boundary.none(), T0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Recording.rejected(1, 20, PATH, StopReason.DISK_LOW, Boundary.at(1), T0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void stopKeepsFilesUpToTheBoundary() {
        assertThat(recording.requestStop(StopReason.DURATION_LIMIT, Boundary.at(100), 5, 6, T0)).isTrue();

        assertThat(recording.getStatus()).isEqualTo(RecordingStatus.RECORDING);
        assertThat(recording.inclusionOf(segment(99, false))).isEqualTo(Inclusion.INCLUDED);
        assertThat(recording.inclusionOf(segment(100, false))).isEqualTo(Inclusion.INCLUDED);
        assertThat(recording.inclusionOf(segment(101, false))).isEqualTo(Inclusion.EXCESS);
    }

    /** 시계가 뒤로 가면 확정 뒤에 생긴 파일의 이름이 경계보다 앞설 수 있다(RC-D036 (3)). */
    @Test
    void fileRegisteredAfterTheBoundaryWasDecidedIsExcessWhateverItsName() {
        recording.requestStop(StopReason.DURATION_LIMIT, Boundary.undetermined(), 5, 6, T0);
        assertThat(recording.inclusionOf(segment(1, true))).isEqualTo(Inclusion.UNKNOWN);
        recording.resolveBoundary(Boundary.at(100));

        assertThat(recording.inclusionOf(segment(1, true))).isEqualTo(Inclusion.EXCESS);
        assertThat(recording.inclusionOf(segment(1, false))).isEqualTo(Inclusion.INCLUDED);
    }

    /** DB의 ck_recordings_not_admitted와 같은 규칙이다. 숨기지 않고 바로 알린다. */
    @Test
    void aRejectedRecordingCannotGetAnIncludedFile() {
        Recording rejected = Recording.rejected(1, 20, PATH, StopReason.DISK_LOW, Boundary.undetermined(), T0);

        assertThatThrownBy(() -> rejected.resolveBoundary(Boundary.at(1))).isInstanceOf(IllegalArgumentException.class);
        assertThat(rejected.getBoundaryState()).isEqualTo(BoundaryState.UNDETERMINED);
        assertThat(rejected.resolveBoundary(Boundary.none())).isTrue();
    }

    @Test
    void stopWithoutIncludedFilesMakesTheRecordingUnavailable() {
        recording.requestStop(StopReason.UNSUPPORTED_CODEC, Boundary.none(), 0, 0, T0);

        assertThat(recording.getStatus()).isEqualTo(RecordingStatus.UNAVAILABLE);
    }

    @Test
    void firstStopWins() {
        recording.requestStop(StopReason.DURATION_LIMIT, Boundary.at(100), 5, 6, T0);

        assertThat(recording.requestStop(StopReason.DISK_LOW, Boundary.none(), 0, 0, T0.plusSeconds(1))).isFalse();
        assertThat(recording.getStopReason()).isEqualTo(StopReason.DURATION_LIMIT);
        assertThat(recording.getStatus()).isEqualTo(RecordingStatus.RECORDING);
        assertThat(recording.getBoundaryOrder()).isEqualTo(100);
    }

    @Test
    void undeterminedBoundaryKeepsTheStopButDoesNotDecideUnavailable() {
        recording.requestStop(StopReason.DISK_UNKNOWN, Boundary.undetermined(), 0, 0, T0);

        assertThat(recording.isStopRequested()).isTrue();
        assertThat(recording.getStatus()).isEqualTo(RecordingStatus.RECORDING);
        assertThat(recording.inclusionOf(segment(1, false))).isEqualTo(Inclusion.UNKNOWN);
        assertThat(recording.finishIngest(T0)).isFalse();
    }

    @Test
    void undeterminedBoundaryCanBeResolvedOnce() {
        recording.requestStop(StopReason.DISK_UNKNOWN, Boundary.undetermined(), 0, 0, T0);

        assertThat(recording.resolveBoundary(Boundary.none())).isTrue();
        assertThat(recording.getStatus()).isEqualTo(RecordingStatus.UNAVAILABLE);
        assertThat(recording.resolveBoundary(Boundary.at(3))).isFalse();
        assertThat(recording.getBoundaryState()).isEqualTo(BoundaryState.NONE);
    }

    @Test
    void boundaryIsNotResolvedWithoutAStop() {
        assertThat(recording.resolveBoundary(Boundary.at(3))).isFalse();
        assertThat(recording.getBoundaryState()).isEqualTo(BoundaryState.NOT_REQUESTED);
    }

    @Test
    void applyResultNeedsAStopAndKeepsTheFirstTime() {
        assertThatThrownBy(() -> recording.markStopApplied(T0)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> recording.markStopConfigRemoved(T0)).isInstanceOf(IllegalStateException.class);

        recording.requestStop(StopReason.DURATION_LIMIT, Boundary.at(1), 0, 0, T0);
        recording.markStopApplied(T0);
        recording.markStopApplied(T0.plusSeconds(9));
        recording.finishIngest(T0);
        recording.markStopConfigRemoved(T0);
        recording.markStopConfigRemoved(T0.plusSeconds(9));

        assertThat(recording.getStopAppliedAt()).isEqualTo(T0_MICROS);
        assertThat(recording.getStopConfigRemovedAt()).isEqualTo(T0_MICROS);
    }

    /** 늦은 파일로 수집이 다시 열리면 중지 설정도 다시 관리한다. 제거하는 사이에 열렸어도 같다. */
    @Test
    void reopenedIngestManagesTheStopAgain() {
        recording.requestStop(StopReason.DURATION_LIMIT, Boundary.at(1), 0, 0, T0);
        recording.finishIngest(T0);
        recording.markStopConfigRemoved(T0);

        recording.reopenIngest(true, T0);
        assertThat(recording.getStopConfigRemovedAt()).isNull();
        recording.markStopConfigRemoved(T0);
        assertThat(recording.getStopConfigRemovedAt()).isNull();
    }

    @Test
    void finishedIngestReopensWhenALateFileAppears() {
        assertThat(recording.finishIngest(T0)).isTrue();
        assertThat(recording.finishIngest(T0.plusSeconds(1))).isFalse();
        assertThat(recording.getIngestFinishedAt()).isEqualTo(T0_MICROS);

        assertThat(recording.reopenIngest(true, T0)).isTrue();
        assertThat(recording.getIngestFinishedAt()).isNull();
        assertThat(recording.reopenIngest(true, T0)).isFalse();
    }
}
