package com.yhs.livestreaming.recording.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.OptionalLong;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** 디스크 보호 판정(RC-D030). RC-T012의 기준 값·조회 실패·해제 조건 몫이다. */
class DiskGuardTest {

    private static final long ADMISSION = 20_000_000_000L;
    private static final long STOP = 10_000_000_000L;

    private long nanos = -5; // 단조 시계는 음수에서 시작할 수도 있다
    private final DiskGuard guard = new DiskGuard(ADMISSION, STOP, Duration.ofMinutes(5), () -> nanos);

    private DiskGuard.Verdict ok(long usable) {
        return guard.record(OptionalLong.of(usable));
    }

    private DiskGuard.Verdict fail() {
        return guard.record(OptionalLong.empty());
    }

    private void elapse(Duration duration) {
        nanos += duration.toNanos();
    }

    @Test
    void splitsExactlyAtTheThresholds() {
        assertThat(ok(ADMISSION)).isEqualTo(new DiskGuard.Verdict(null, null, null));
        assertThat(ok(ADMISSION - 1)).isEqualTo(new DiskGuard.Verdict(StopReason.DISK_LOW, -5L, null));
        assertThat(ok(STOP)).isEqualTo(new DiskGuard.Verdict(StopReason.DISK_LOW, -5L, null));
        assertThat(ok(STOP - 1)).isEqualTo(new DiskGuard.Verdict(StopReason.DISK_LOW, -5L, StopReason.DISK_LOW));
    }

    @Test
    void keepsThePreviousVerdictForTwoFailuresAndBlocksOnTheThird() {
        ok(ADMISSION);

        assertThat(fail().admissionBlock()).isNull();
        assertThat(fail().admissionBlock()).isNull();
        assertThat(fail().admissionBlock()).isEqualTo(StopReason.DISK_UNKNOWN);
        assertThat(guard.current().runningStop()).isNull();
    }

    @Test
    void blocksOnTheFirstFailureWhenThereIsNoPreviousVerdict() {
        assertThat(fail().admissionBlock()).isEqualTo(StopReason.DISK_UNKNOWN);
    }

    @Test
    void blocksBeforeTheFirstCheck() {
        assertThat(guard.current().admissionBlock()).isEqualTo(StopReason.DISK_UNKNOWN);
        assertThat(guard.current().runningStop()).isNull();
    }

    @Test
    void stopsRunningRecordingsFiveMinutesAfterTheFirstConsecutiveFailure() {
        ok(ADMISSION);
        fail();
        elapse(Duration.ofMinutes(5).minusNanos(1));
        assertThat(fail().runningStop()).isNull();
        elapse(Duration.ofNanos(1));
        assertThat(fail().runningStop()).isEqualTo(StopReason.DISK_UNKNOWN);
    }

    @Test
    void measuresFiveMinutesFromTheLatestRunOfFailures() {
        ok(ADMISSION);
        fail();
        elapse(Duration.ofMinutes(4));
        ok(ADMISSION);
        fail();
        elapse(Duration.ofMinutes(4));

        assertThat(fail().runningStop()).isNull();
    }

    @Test
    void keepsTheRunningStopWhileTheCheckFailsAfterwards() {
        ok(STOP - 1);

        assertThat(fail().runningStop()).isEqualTo(StopReason.DISK_LOW);
        assertThat(fail().admissionBlock()).isEqualTo(StopReason.DISK_LOW);
    }

    @Test
    void appliesLowSpaceImmediatelyEvenRightAfterFailures() {
        ok(ADMISSION);
        fail();

        assertThat(ok(STOP - 1)).isEqualTo(new DiskGuard.Verdict(StopReason.DISK_LOW, -5L, StopReason.DISK_LOW));
    }

    @Test
    void liftsTheBlockOnlyAfterThreeConsecutiveSufficientChecks() {
        ok(ADMISSION - 1);

        assertThat(ok(ADMISSION).admissionBlock()).isNotNull();
        assertThat(ok(ADMISSION).admissionBlock()).isNotNull();
        assertThat(ok(ADMISSION)).isEqualTo(new DiskGuard.Verdict(null, null, null));
    }

    @Test
    void restartsTheRecoveryCountAfterAFailureOrAShortage() {
        ok(ADMISSION - 1);
        ok(ADMISSION);
        ok(ADMISSION);
        fail();
        ok(ADMISSION);
        ok(ADMISSION);
        assertThat(guard.current().admissionBlock()).isNotNull();
        ok(ADMISSION - 1);
        ok(ADMISSION);
        ok(ADMISSION);
        assertThat(guard.current().admissionBlock()).isNotNull();
        assertThat(ok(ADMISSION).admissionBlock()).isNull();
    }

    @Test
    void doesNotNeedThreeChecksWhenTheFirstCheckIsSufficient() {
        assertThat(ok(ADMISSION).admissionBlock()).isNull();
    }

    @ParameterizedTest
    @CsvSource({"10, 10", "9, 10", "10, 0", "10, -1"})
    void rejectsThresholdsInTheWrongOrder(long admission, long stop) {
        assertThatThrownBy(() -> new DiskGuard(admission, stop, Duration.ofMinutes(5), () -> 0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void usesElapsedTimeNotTheNumberOfChecks() {
        ok(ADMISSION);
        for (int i = 0; i < 100; i++) {
            fail();
            nanos += TimeUnit.MILLISECONDS.toNanos(10);
        }
        assertThat(guard.current().runningStop()).isNull();
    }
}
