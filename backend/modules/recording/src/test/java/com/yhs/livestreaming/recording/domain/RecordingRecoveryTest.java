package com.yhs.livestreaming.recording.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.test.util.ReflectionTestUtils;

/** 재시도, 고착, 강제로 정한 경계, 수집 단계의 보류, 공개를 내리는 전이(RC-T070~RC-T073). */
class RecordingRecoveryTest {

    private static final String HEX = "0123456789abcdef0123456789abcdef";
    private static final Instant T0 = Instant.parse("2026-12-30T00:00:00Z");

    private static Recording finished() {
        Recording recording = Recording.start(1, 2, HEX);
        recording.finishIngest(T0);
        return recording;
    }

    private static Recording stopped(boolean admitted) {
        Recording recording = admitted ? Recording.start(1, 2, HEX)
                : Recording.rejected(1, 2, HEX, StopReason.STORAGE_LIMIT, Boundary.undetermined(), T0);
        if (admitted) {
            recording.requestStop(StopReason.DURATION_LIMIT, Boundary.undetermined(), 1, 1, T0);
        }
        return recording;
    }

    private static RecordingSegment segment(int second, boolean afterStop) {
        return RecordingSegment.open(1, RecordingFile.fromName(HEX, "2026-12-30_00-00-%02d-000000_Z.mp4"
                .formatted(second)).orElseThrow(), afterStop, false);
    }

    private static Instant fail(Recording recording, String token, Instant at) {
        assertThat(recording.startProcessing(token, at)).isTrue();
        assertThat(recording.failProcessing(token, ProcessStage.MERGE, 5, at)).isTrue();
        return at;
    }

    // ---- 재시도(RC-D059) ----

    @Test
    void retriesAfterTenMinutesOneHourAndSixHoursAndThenGivesUp() {
        Recording recording = finished();
        Instant at = fail(recording, "t0", T0);
        for (Duration wait : new Duration[] {Duration.ofMinutes(10), Duration.ofHours(1), Duration.ofHours(6)}) {
            Instant due = at.plus(wait);
            assertThat(recording.getNextRetryAt()).isEqualTo(due);
            assertThat(recording.startProcessing("early", due.minusMillis(1))).isFalse();
            at = fail(recording, "t" + wait, due);
        }

        assertThat(recording.getFailureCount()).isEqualTo(4);
        assertThat(recording.getNextRetryAt()).isNull();
        assertThat(recording.startProcessing("more", at.plus(Duration.ofDays(9)))).isFalse();
        assertThat(recording.getStatus()).isEqualTo(RecordingStatus.FAILED);
    }

    @Test
    void anInterruptedJobCountsLikeAnyOtherFailure() {
        Recording recording = finished();
        recording.startProcessing("lost", T0);

        assertThat(recording.recoverInterrupted("other", T0)).isFalse();
        assertThat(recording.recoverInterrupted("lost", T0.plusSeconds(7))).isTrue();

        assertThat(recording.getStatus()).isEqualTo(RecordingStatus.FAILED);
        assertThat(recording.getFailedStage()).isEqualTo(ProcessStage.INTERRUPTED);
        assertThat(recording.getFailedElapsedMs()).isEqualTo(7_000);
        assertThat(recording.getNextRetryAt()).isEqualTo(T0.plusSeconds(7).plus(Duration.ofMinutes(10)));
    }

    /** 서버 시계가 뒤로 가도 걸린 시간이 음수가 돼 회수가 실패하면 안 된다. */
    @Test
    void recoversAnInterruptedJobEvenWhenTheClockWentBack() {
        Recording recording = finished();
        recording.startProcessing("lost", T0);

        assertThat(recording.recoverInterrupted("lost", T0.minusSeconds(7))).isTrue();
        assertThat(recording.getFailedElapsedMs()).isZero();
    }

    @Test
    void releasingDoesNotCountAndKeepsEarlierFailures() {
        Recording recording = finished();
        Instant due = fail(recording, "a", T0).plus(Duration.ofMinutes(10));
        recording.startProcessing("b", due);
        recording.releaseProcessing("b");

        assertThat(recording.getFailureCount()).isEqualTo(1);
        assertThat(recording.startProcessing("c", due)).isTrue();
    }

    @Test
    void changedInputStartsCountingAgain() {
        Recording recording = finished();
        fail(recording, "a", T0);
        recording.reopenIngest(true, T0);

        assertThat(recording.getFailureCount()).isZero();
        assertThat(recording.getNextRetryAt()).isNull();
    }

    /** 원본이 사라져 다시 확인하는 것은 입력이 바뀐 것이 아니다. */
    @Test
    void waitingForSourcesKeepsTheCount() {
        Recording recording = finished();
        Instant due = fail(recording, "a", T0).plus(Duration.ofMinutes(10));
        recording.startProcessing("b", due);

        assertThat(recording.awaitSources("other")).isFalse();
        assertThat(recording.awaitSources("b")).isTrue();

        assertThat(recording.getStatus()).isEqualTo(RecordingStatus.RECORDING);
        assertThat(recording.getIngestFinishedAt()).isNull();
        assertThat(recording.getProcessToken()).isNull();
        assertThat(recording.getFailureCount()).isEqualTo(1);
    }

    /** RC-BE-05가 남긴 실패에는 횟수가 없다. 한 번도 다시 하지 않은 것이라 바로 다시 한다. */
    @Test
    void aFailureLeftByThePreviousVersionIsDue() {
        Recording recording = finished();
        fail(recording, "a", T0);
        org.springframework.test.util.ReflectionTestUtils.setField(recording, "failureCount", 0);
        org.springframework.test.util.ReflectionTestUtils.setField(recording, "nextRetryAt", null);

        assertThat(recording.startProcessing("b", T0)).isTrue();
    }

    @Test
    void aFailedUploadIsRetriedByMergingAgain() {
        Recording recording = finished();
        recording.startProcessing("a", T0);
        recording.completeProcessing("a");
        recording.failUpload("a", 1, T0);

        assertThat(recording.getNextRetryAt()).isEqualTo(T0.plus(Duration.ofMinutes(10)));
        assertThat(recording.startProcessing("b", T0.plus(Duration.ofMinutes(10)))).isTrue();
        assertThat(recording.getFailedStage()).isNull();
    }

    /** 바뀐 입력이 마감된 뒤에만 다시 처리한다(RC-D060 (1)). */
    @Test
    void anInvalidatedResultIsProcessedOnlyAfterIngestFinishesAgain() {
        Recording recording = finished();
        recording.startProcessing("a", T0);
        recording.withhold("a", HoldReason.UNDETERMINED);
        assertThat(recording.startProcessing("same input", T0)).isFalse();

        recording.reopenIngest(true, T0);
        assertThat(recording.getResultInvalidatedAt()).isNotNull();
        assertThat(recording.startProcessing("still open", T0)).isFalse();

        recording.finishIngest(T0);
        assertThat(recording.startProcessing("b", T0)).isTrue();
        assertThat(recording.getResultInvalidatedAt()).isNull();
    }

    // ---- 강제로 정한 경계(RC-D061, RC-D066 (1)) ----

    @Test
    void forcesTheBoundaryAtTheLastProvenFileAndKeepsTheRest() {
        Recording recording = stopped(true);
        RecordingSegment proven = segment(10, false);
        RecordingSegment doubtful = segment(5, true);

        assertThat(recording.forceBoundary(Boundary.at(proven.getStartOrder()))).isTrue();

        assertThat(recording.isBoundaryForced()).isTrue();
        assertThat(recording.inclusionOf(proven)).isEqualTo(Inclusion.INCLUDED);
        assertThat(recording.inclusionOf(doubtful)).as("초과로 보면 지워진다").isEqualTo(Inclusion.UNKNOWN);
        assertThat(recording.inclusionOf(segment(50, true))).isEqualTo(Inclusion.UNKNOWN);
        assertThat(recording.finishIngest(T0)).isTrue();
    }

    @Test
    void anUnforcedBoundaryStillMarksLaterFilesAsExcess() {
        Recording recording = stopped(true);
        recording.resolveBoundary(Boundary.at(segment(10, false).getStartOrder()));

        assertThat(recording.isBoundaryForced()).isFalse();
        assertThat(recording.inclusionOf(segment(20, true))).isEqualTo(Inclusion.EXCESS);
        assertThat(recording.forceBoundary(Boundary.none())).as("정한 경계는 바꾸지 않는다").isFalse();
    }

    @Test
    void aRejectedRecordingEndsUnavailableWithItsReasonAndKeepsDoubtfulFiles() {
        Recording recording = stopped(false);

        assertThat(recording.forceBoundary(Boundary.none())).isTrue();

        assertThat(recording.getStatus()).isEqualTo(RecordingStatus.UNAVAILABLE);
        assertThat(recording.getStopReason()).isEqualTo(StopReason.STORAGE_LIMIT);
        assertThat(recording.getHoldReason()).isNull();
        assertThat(recording.inclusionOf(segment(10, true))).isEqualTo(Inclusion.UNKNOWN);
        assertThat(recording.finishIngest(T0)).isTrue();
        assertThat(recording.startProcessing("a", T0)).isFalse();
    }

    // ---- 수집 단계의 보류 ----

    /** 보류 상태는 주기 검사 대상에서 빠진 뒤에만 된다. 이전 버전이 새 사유를 읽다가 검사 전체가 멈추지 않게 한다. */
    @Test
    void holdsAnUnprovableRecordingOnlyAfterTheStopConfigIsGone() {
        Recording recording = stopped(true);
        assertThat(recording.finishIngest(T0)).isFalse();

        assertThat(recording.finishIngestHeld(HoldReason.BOUNDARY_UNKNOWN, "hold", T0)).isTrue();
        assertThat(recording.getStatus()).isEqualTo(RecordingStatus.RECORDING);
        assertThat(recording.startProcessing("a", T0)).isFalse();

        recording.markStopApplied(T0);
        recording.markStopConfigRemoved(T0);

        assertThat(recording.getStatus()).isEqualTo(RecordingStatus.WITHHELD);
        assertThat(recording.getHoldReason()).isEqualTo(HoldReason.BOUNDARY_UNKNOWN);
        assertThat(recording.inclusionOf(segment(10, true))).isEqualTo(Inclusion.UNKNOWN);
    }

    @Test
    void holdsMissingSourcesAtOnceWithoutAStopAndProcessesAgainWhenTheyReturn() {
        Recording recording = Recording.start(1, 2, HEX);
        assertThat(recording.finishIngestHeld(HoldReason.LOST, "hold", T0)).isTrue();
        assertThat(recording.getStatus()).isEqualTo(RecordingStatus.WITHHELD);
        assertThat(recording.isWaitingForSources()).isTrue();

        assertThat(recording.reopenIngest(true, T0)).isTrue();
        assertThat(recording.isWaitingForSources()).isFalse();
        recording.finishIngest(T0);
        assertThat(recording.startProcessing("a", T0)).isTrue();
    }

    /** 영상을 검사해 유실로 판정한 것은 파일이 그대로라 다시 볼 이유가 없다. */
    @Test
    void aJudgedLossIsNotWaitingForSources() {
        Recording recording = finished();
        recording.startProcessing("a", T0);
        recording.withhold("a", HoldReason.LOST);

        assertThat(recording.isWaitingForSources()).isFalse();
    }

    // ---- 공개를 내린다(RC-D062) ----

    /** 이전 버전의 Backend는 공개를 내린 녹화를 몰라 늦은 파일이 오면 처음 상태로 되돌린다. 다시 올려도 재처리해 공개하지 않는다. */
    @Test
    void neverProcessesARecordingThatWasPublishedBefore() {
        Recording recording = finished();
        ReflectionTestUtils.setField(recording, "publishedAt", T0);
        ReflectionTestUtils.setField(recording, "withdrawnAt", T0);
        assertThat(recording.startProcessing("b", T0.plusSeconds(10))).isFalse();
    }

    @Test
    void withdrawsAPublicationAndNeverReopensIt() {
        Recording recording = finished();
        recording.startProcessing("a", T0);
        recording.completeProcessing("a");
        recording.publish("a", T0, T0);

        assertThat(recording.withdraw("other", T0)).isFalse();
        assertThat(recording.withdraw("a", T0.plusSeconds(1))).isTrue();

        assertThat(recording.getStatus()).isEqualTo(RecordingStatus.WITHHELD);
        assertThat(recording.getHoldReason()).isEqualTo(HoldReason.LOST);
        assertThat(recording.getProcessToken()).isEqualTo("a");
        assertThat(recording.hasBeenPublished()).isTrue();
        assertThat(recording.reopenIngest(true, T0)).as("원본을 지워 다시 병합할 수 없다").isFalse();
    }

    @ParameterizedTest
    @EnumSource(value = RecordingStatus.class, names = {"RECORDING", "PROCESSED"})
    void onlyAPublicationCanBeWithdrawn(RecordingStatus status) {
        Recording recording = finished();
        if (status == RecordingStatus.PROCESSED) {
            recording.startProcessing("a", T0);
            recording.completeProcessing("a");
        }
        assertThat(recording.withdraw("a", T0)).isFalse();
    }

    /** 원본이 달라 수집으로 돌려보낸 뒤 실제로 바뀐 것을 확인하면 새 입력이다(RC-D059 (3)). */
    @Test
    void aChangedInputStartsTheCountAgainEvenWhileIngestIsOpen() {
        Recording recording = Recording.start(1, 2, "0123456789abcdef0123456789abcdef");
        Instant now = Instant.parse("2026-12-30T00:00:00Z");
        recording.finishIngest(now);
        recording.startProcessing("a", now);
        recording.failProcessing("a", ProcessStage.MERGE, 1, now);
        recording.startProcessing("b", now.plusSeconds(600));
        recording.awaitSources("b");
        assertThat(recording.getFailureCount()).isEqualTo(1);

        recording.reopenIngest(true, now.plusSeconds(601));

        assertThat(recording.getFailureCount()).isZero();
    }
}
