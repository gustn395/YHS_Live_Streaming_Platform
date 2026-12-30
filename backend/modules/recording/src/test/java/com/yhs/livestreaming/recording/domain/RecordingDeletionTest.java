package com.yhs.livestreaming.recording.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** 삭제 표시와 물리 정리의 진행(RC-D069·RC-D072·RC-D075·RC-D076, RC-T036·RC-T090·RC-T091). */
class RecordingDeletionTest {

    private static final Instant T0 = Instant.parse("2026-12-30T00:00:00Z");
    private static final Instant LATER = T0.plusSeconds(60);

    private static Recording open() {
        return Recording.start(1, 2, "0123456789abcdef0123456789abcdef");
    }

    private static Recording finished() {
        Recording recording = open();
        recording.finishIngest(T0);
        return recording;
    }

    private static Recording processing() {
        Recording recording = finished();
        recording.startProcessing("t", T0);
        return recording;
    }

    private static Recording processed() {
        Recording recording = processing();
        recording.completeProcessing("t");
        return recording;
    }

    private static Recording published() {
        Recording recording = processed();
        recording.publish("t", T0, T0);
        return recording;
    }

    /** 이전 버전이 처리하거나 공개하지 않는 상태로 바뀐다. 공개한 적이 없으면 공개 이력을 만들지 않는다. */
    @Test
    void anUnpublishedRecordingIsWithheldWithoutAPublicationHistory() {
        Recording failed = processing();
        failed.failProcessing("t", ProcessStage.MERGE, 5, T0);
        for (Recording recording : new Recording[] {finished(), processing(), processed(), failed}) {
            assertThat(recording.delete(LATER)).isTrue();

            assertThat(recording.isDeleted()).isTrue();
            assertThat(recording.getStatus()).isEqualTo(RecordingStatus.WITHHELD);
            assertThat(recording.getHoldReason()).as("삭제를 보류 이유로 꾸미지 않는다").isNull();
            assertThat(recording.getFailedStage()).isNull();
            assertThat(recording.getProcessToken()).isNotNull();
            assertThat(recording.getProcessStartedAt()).isNotNull();
            assertThat(recording.getPublishedAt()).isNull();
            assertThat(recording.getWithdrawnAt()).isNull();
        }
    }

    @Test
    void aPublishedRecordingKeepsWhenItWasPublished() {
        Recording recording = published();
        recording.delete(LATER);
        assertThat(recording.getStatus()).isEqualTo(RecordingStatus.WITHHELD);
        assertThat(recording.getPublishedAt()).isEqualTo(T0);
        assertThat(recording.getWithdrawnAt()).isEqualTo(LATER);
    }

    @Test
    void aWithheldRecordingKeepsItsReasonAndAWithdrawalItsTime() {
        Recording withheld = processing();
        withheld.withhold("t", HoldReason.UNDETERMINED);
        withheld.delete(LATER);
        assertThat(withheld.getHoldReason()).isEqualTo(HoldReason.UNDETERMINED);

        Recording withdrawn = published();
        withdrawn.withdraw("t", T0.plusSeconds(1));
        withdrawn.delete(LATER);
        assertThat(withdrawn.getWithdrawnAt()).isEqualTo(T0.plusSeconds(1));
    }

    @Test
    void anUnavailableRecordingStaysUnavailable() {
        Recording recording = Recording.rejected(1, 2, "0123456789abcdef0123456789abcdef", StopReason.DISK_LOW,
                Boundary.none(), T0);
        recording.finishIngest(T0);
        recording.markStopConfigRemoved(T0);
        recording.delete(LATER);
        assertThat(recording.getStatus()).isEqualTo(RecordingStatus.UNAVAILABLE);
    }

    @Test
    void aSecondDeletionChangesNothing() {
        Recording recording = published();
        recording.delete(LATER);
        assertThat(recording.delete(LATER.plusSeconds(1))).isFalse();
        assertThat(recording.getDeletedAt()).isEqualTo(LATER);
    }

    // ---- 진행 중이던 작업과 겹칠 때 ----

    @Test
    void aRunningMergeLosesItsRecording() {
        Recording recording = processing();
        recording.delete(LATER);
        assertThat(recording.isProcessedBy("t")).isFalse();
        assertThat(recording.getProcessToken()).as("결과가 커밋됐다고 오해하지 않게 한다").isNotEqualTo("t");
        assertThat(recording.completeProcessing("t")).isFalse();
        assertThat(recording.failProcessing("t", ProcessStage.MERGE, 1, LATER)).isFalse();
    }

    @Test
    void aRunningUploadCannotPublish() {
        Recording recording = processed();
        recording.delete(LATER);
        assertThat(recording.getProcessToken()).as("올린 객체를 찾을 때 쓴다").isEqualTo("t");
        assertThat(recording.publish("t", T0, LATER)).isFalse();
    }

    @Test
    void neverStartsOrReopensAgain() {
        Recording recording = finished();
        recording.delete(LATER);
        assertThat(recording.reopenIngest(true, LATER)).isFalse();
        assertThat(recording.startProcessing("b", LATER)).isFalse();

        Recording missing = open();
        missing.finishIngestHeld(HoldReason.LOST, "h", T0);
        missing.delete(LATER);
        assertThat(missing.isWaitingForSources()).as("원본이 돌아와도 되살리지 않는다").isFalse();
    }

    // ---- 수집이 덜 끝난 녹화 ----

    @Test
    void anOpenRecordingIsWithheldOnceItsIngestAndStopAreSettled() {
        Recording recording = open();
        recording.requestStop(StopReason.DURATION_LIMIT, Boundary.at(5), 1, 1, T0);
        recording.delete(LATER);
        assertThat(recording.getStatus()).as("주기 검사가 읽는 녹화에는 새 상태를 두지 않는다").isEqualTo(RecordingStatus.RECORDING);
        assertThat(recording.isPurgeable()).isFalse();

        recording.finishIngest(LATER);
        assertThat(recording.getStatus()).isEqualTo(RecordingStatus.RECORDING);
        recording.markStopConfigRemoved(LATER);
        assertThat(recording.getStatus()).isEqualTo(RecordingStatus.WITHHELD);
        assertThat(recording.isPurgeable()).isTrue();
    }

    /** 삭제한 녹화는 원본이나 경계를 더 따지지 않고 수집을 끝낸다. */
    @Test
    void aDeletedIngestEndsWithoutProvingItsBoundary() {
        Recording recording = open();
        recording.requestStop(StopReason.DURATION_LIMIT, Boundary.undetermined(), 1, 1, T0);
        assertThat(recording.finishDeletedIngest(T0)).as("삭제하지 않은 녹화에는 쓰지 않는다").isFalse();
        recording.delete(T0);
        assertThat(recording.finishDeletedIngest(LATER)).isTrue();
        assertThat(recording.getIngestFinishedAt()).isEqualTo(LATER);
        assertThat(recording.getBoundaryState()).isEqualTo(BoundaryState.NONE);
        assertThat(recording.finishDeletedIngest(LATER)).isFalse();
    }

    // ---- 물리 정리 ----

    @Test
    void retriesAfterTenMinutesAnHourSixHoursAndThenDaily() {
        Recording recording = finished();
        recording.delete(T0);
        for (Duration wait : new Duration[] {Duration.ofMinutes(10), Duration.ofHours(1), Duration.ofHours(6),
                Duration.ofDays(1), Duration.ofDays(1)}) {
            recording.localPurgeFailed(T0);
            assertThat(recording.getLocalPurgeNextAt()).isEqualTo(T0.plus(wait));
            recording.objectPurgeFailed(LATER);
            assertThat(recording.getObjectPurgeNextAt()).isEqualTo(LATER.plus(wait));
        }
        assertThat(recording.getLocalPurgeFailureCount()).isEqualTo(5);
        assertThat(recording.getObjectPurgeFailureCount()).isEqualTo(5);
        assertThat(recording.getStatus()).as("삭제 상태는 물리 정리와 관계없다").isEqualTo(RecordingStatus.WITHHELD);
    }

    @Test
    void finishesInTwoStepsAndStartsOverForALateFile() {
        Recording recording = finished();
        recording.delete(T0);
        recording.localPurgeFailed(T0);
        recording.objectPurgeFailed(T0);
        assertThat(recording.markPurged(T0)).as("로컬 파일이 먼저다").isFalse();
        assertThat(recording.markLocalPurged(T0)).isTrue();
        assertThat(recording.getLocalPurgeNextAt()).isNull();
        assertThat(recording.getLocalPurgeFailureCount()).isZero();
        assertThat(recording.getObjectPurgeNextAt()).as("객체의 재시도는 따로 센다").isNotNull();
        assertThat(recording.markPurged(LATER)).isTrue();
        assertThat(recording.getPurgedAt()).isEqualTo(LATER);
        assertThat(recording.getObjectPurgeNextAt()).isNull();
        assertThat(recording.getObjectPurgeFailureCount()).isZero();
        assertThat(recording.isPurgeable()).isFalse();

        assertThat(recording.purgeAgain()).isTrue();
        assertThat(recording.getLocalPurgedAt()).isNull();
        assertThat(recording.getPurgedAt()).isNull();
        assertThat(recording.isPurgeable()).isTrue();
        assertThat(recording.purgeAgain()).as("이미 정리할 차례다").isFalse();
    }

    @Test
    void aRunningMergeOfAnExpiredRecordingIsNotPurgedUnderneath() {
        assertThat(processing().isPurgeable()).isFalse();
    }
}
