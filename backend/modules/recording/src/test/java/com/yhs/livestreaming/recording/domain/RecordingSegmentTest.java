package com.yhs.livestreaming.recording.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** 구간의 마감·길이·변경 감지 규칙(RC-D033). RC-T004·RC-T005의 규칙 몫이다. */
class RecordingSegmentTest {

    private static final RecordingFile FILE = RecordingFile
            .fromName("0123456789abcdef0123456789abcdef", "2026-12-27_09-00-00-000000_Z.mp4").orElseThrow();
    private static final Instant START = Instant.parse("2026-12-27T09:00:00Z");

    private final RecordingSegment segment = RecordingSegment.open(7, FILE, false, false);

    @Test
    void hookCloseKeepsTheReportedDuration() {
        assertThat(segment.isClosed()).isFalse();
        assertThat(segment.close(CloseEvidence.HOOK, Duration.ofNanos(10_020_011_110L), 500, START.plusSeconds(12),
                START.plusSeconds(13))).isTrue();

        assertThat(segment.isClosed()).isTrue();
        assertThat(segment.getDurationMs()).isEqualTo(10_020);
        assertThat(segment.getDurationSource()).isEqualTo(DurationSource.HOOK);
        assertThat(segment.getSizeBytes()).isEqualTo(500);
    }

    @Test
    void closeWithoutAReportedDurationEstimatesIt() {
        segment.close(CloseEvidence.INDIRECT, null, 500, START.plusSeconds(12), START.plusSeconds(60));

        assertThat(segment.getDurationMs()).isEqualTo(12_000);
        assertThat(segment.getDurationSource()).isEqualTo(DurationSource.ESTIMATED);
    }

    @Test
    void abnormalDurationsAreNotStoredAsValues() {
        assertThat(RecordingSegment.estimateMillis(START, START.minusMillis(1))).isNull();
        assertThat(RecordingSegment.estimateMillis(START, START.plus(Duration.ofHours(24)).plusMillis(1))).isNull();

        segment.close(CloseEvidence.HOOK, Duration.ofSeconds(-1), 500, START.minusSeconds(5), START.plusSeconds(60));

        assertThat(segment.isClosed()).isTrue();
        assertThat(segment.getDurationMs()).isNull();
        assertThat(segment.getDurationSource()).isNull();
    }

    @Test
    void lateCompleteHookReplacesAnIndirectCloseButNotTheOtherWayAround() {
        segment.close(CloseEvidence.INDIRECT, null, 500, START.plusSeconds(12), START.plusSeconds(60));
        assertThat(segment.close(CloseEvidence.HOOK, Duration.ofSeconds(11), 500, START.plusSeconds(12),
                START.plusSeconds(61))).isTrue();
        assertThat(segment.close(CloseEvidence.INDIRECT, null, 500, START.plusSeconds(12), START.plusSeconds(62)))
                .isFalse();

        assertThat(segment.getCloseEvidence()).isEqualTo(CloseEvidence.HOOK);
        assertThat(segment.getDurationMs()).isEqualTo(11_000);
    }

    @Test
    void repeatedHookChangesNothing() {
        segment.close(CloseEvidence.HOOK, Duration.ofSeconds(11), 500, START.plusSeconds(12), START.plusSeconds(13));

        assertThat(segment.close(CloseEvidence.HOOK, Duration.ofSeconds(99), 999, START.plusSeconds(99),
                START.plusSeconds(99))).isFalse();
        assertThat(segment.getDurationMs()).isEqualTo(11_000);
        assertThat(segment.getSizeBytes()).isEqualTo(500);
    }

    @Test
    void reopensWhenTheFileChangedAfterClose() {
        segment.close(CloseEvidence.INDIRECT, null, 500, START.plusSeconds(12), START.plusSeconds(60));

        assertThat(segment.reopenIfChanged(500, START.plusSeconds(12))).isFalse();
        assertThat(segment.reopenIfChanged(501, START.plusSeconds(12))).isTrue();
        assertThat(segment.isClosed()).isFalse();
        assertThat(segment.getDurationMs()).isNull();
        assertThat(segment.getSizeBytes()).isNull();
    }

    @Test
    void onlyClosedSegmentsCanBeMarkedDeleted() {
        assertThatThrownBy(() -> segment.markExcessDeleted(START)).isInstanceOf(IllegalStateException.class);
    }
}
