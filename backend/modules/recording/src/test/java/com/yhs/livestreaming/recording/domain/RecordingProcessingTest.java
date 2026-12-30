package com.yhs.livestreaming.recording.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** 후처리 작업의 소유권과 결과 무효화(RC-T058). */
class RecordingProcessingTest {

    private static final Instant T0 = Instant.parse("2026-12-29T00:00:00Z");

    private static Recording finished() {
        Recording recording = Recording.start(1, 2, "0123456789abcdef0123456789abcdef");
        recording.finishIngest(T0);
        return recording;
    }

    @Test
    void startsOnlyAfterIngestIsFinishedAndOnlyOnce() {
        Recording open = Recording.start(1, 2, "0123456789abcdef0123456789abcdef");
        assertThat(open.startProcessing("a", T0)).isFalse();

        Recording recording = finished();
        assertThat(recording.startProcessing("a", T0)).isTrue();
        assertThat(recording.getStatus()).isEqualTo(RecordingStatus.PROCESSING);
        assertThat(recording.startProcessing("b", T0)).isFalse();
        assertThat(recording.isProcessedBy("a")).isTrue();
        assertThat(recording.isProcessedBy("b")).isFalse();
    }

    /** 새 상태가 주기 검사 대상(findOpen)에 들어가면 이전 Backend가 목록을 읽지 못해 모든 녹화의 보호가 멈춘다. */
    @Test
    void doesNotStartWhileStopConfigIsStillManaged() {
        Recording recording = Recording.start(1, 2, "0123456789abcdef0123456789abcdef");
        recording.requestStop(StopReason.DURATION_LIMIT, Boundary.at(5), 1, 1, T0);
        recording.finishIngest(T0);
        assertThat(recording.startProcessing("a", T0)).isFalse();

        recording.markStopApplied(T0);
        recording.markStopConfigRemoved(T0);
        assertThat(recording.startProcessing("a", T0)).isTrue();
    }

    @Test
    void aPreviousJobCannotFinishOrReleaseTheCurrentOne() {
        Recording recording = finished();
        recording.startProcessing("old", T0);
        recording.releaseProcessing("old");
        assertThat(recording.getStatus()).isEqualTo(RecordingStatus.RECORDING);
        recording.startProcessing("new", T0);

        assertThat(recording.completeProcessing("old")).isFalse();
        assertThat(recording.withhold("old", HoldReason.LOST)).isFalse();
        assertThat(recording.failProcessing("old", ProcessStage.MERGE, 1, T0)).isFalse();
        assertThat(recording.releaseProcessing("old")).isFalse();
        assertThat(recording.isProcessedBy("new")).isTrue();
    }

    @Test
    void reopeningWhileProcessingRevokesTheJob() {
        Recording recording = finished();
        recording.startProcessing("a", T0);

        assertThat(recording.reopenIngest(true, T0)).isTrue();

        assertThat(recording.getStatus()).isEqualTo(RecordingStatus.RECORDING);
        assertThat(recording.completeProcessing("a")).isFalse();
        assertThat(recording.getResultInvalidatedAt()).isNull();
        recording.finishIngest(T0);
        assertThat(recording.startProcessing("b", T0)).isTrue();
    }

    @ParameterizedTest
    @EnumSource(value = RecordingStatus.class, names = {"PROCESSED", "WITHHELD", "FAILED"})
    void reopeningAfterAResultInvalidatesItUntilTheInputIsClosedAgain(RecordingStatus settled) {
        Recording recording = finished();
        recording.startProcessing("a", T0);
        switch (settled) {
            case PROCESSED -> recording.completeProcessing("a");
            case WITHHELD -> recording.withhold("a", HoldReason.UNDETERMINED);
            default -> recording.failProcessing("a", ProcessStage.VERIFY, 10, T0);
        }
        assertThat(recording.getStatus()).isEqualTo(settled);

        recording.reopenIngest(true, T0.plusSeconds(1));

        assertThat(recording.getStatus()).isEqualTo(RecordingStatus.RECORDING);
        assertThat(recording.getResultInvalidatedAt()).isEqualTo(T0.plusSeconds(1));
        assertThat(recording.getHoldReason()).isNull();
        assertThat(recording.startProcessing("b", T0)).isFalse();
        recording.finishIngest(T0.plusSeconds(2));
        assertThat(recording.startProcessing("b", T0)).isTrue();
    }
}
