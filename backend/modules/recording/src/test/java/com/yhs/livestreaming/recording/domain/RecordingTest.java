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

    @Test
    void startsAdmittedWithEveryFileIncluded() {
        assertThat(recording.getStatus()).isEqualTo(RecordingStatus.RECORDING);
        assertThat(recording.isAdmitted()).isTrue();
        assertThat(recording.isStopRequested()).isFalse();
        assertThat(recording.getBoundaryState()).isEqualTo(BoundaryState.NOT_REQUESTED);
        assertThat(recording.inclusionOf(Long.MAX_VALUE)).isEqualTo(Inclusion.INCLUDED);
    }

    @Test
    void rejectedRecordingIsUnavailableAndIncludesNothing() {
        Recording rejected = Recording.rejected(1, 20, PATH, StopReason.DISK_LOW, Boundary.none(), T0);

        assertThat(rejected.isAdmitted()).isFalse();
        assertThat(rejected.getStatus()).isEqualTo(RecordingStatus.UNAVAILABLE);
        assertThat(rejected.getStopReason()).isEqualTo(StopReason.DISK_LOW);
        assertThat(rejected.getStopRequestedAt()).isEqualTo(T0_MICROS);
        assertThat(rejected.inclusionOf(1)).isEqualTo(Inclusion.EXCESS);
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
        assertThat(recording.inclusionOf(99)).isEqualTo(Inclusion.INCLUDED);
        assertThat(recording.inclusionOf(100)).isEqualTo(Inclusion.INCLUDED);
        assertThat(recording.inclusionOf(101)).isEqualTo(Inclusion.EXCESS);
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
        assertThat(recording.inclusionOf(1)).isEqualTo(Inclusion.UNKNOWN);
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
        recording.markStopConfigRemoved(T0);

        assertThat(recording.getStopAppliedAt()).isEqualTo(T0_MICROS);
        assertThat(recording.getStopConfigRemovedAt()).isEqualTo(T0_MICROS);
    }

    @Test
    void finishedIngestReopensWhenALateFileAppears() {
        assertThat(recording.finishIngest(T0)).isTrue();
        assertThat(recording.finishIngest(T0.plusSeconds(1))).isFalse();
        assertThat(recording.getIngestFinishedAt()).isEqualTo(T0_MICROS);

        assertThat(recording.reopenIngest()).isTrue();
        assertThat(recording.getIngestFinishedAt()).isNull();
        assertThat(recording.reopenIngest()).isFalse();
    }
}
