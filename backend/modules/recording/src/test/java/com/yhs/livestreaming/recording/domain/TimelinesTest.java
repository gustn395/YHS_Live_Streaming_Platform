package com.yhs.livestreaming.recording.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 구간마다 파일 이름의 시각으로 시작점을 잡는다(RC-D023·RC-D041 (7), RC-T016). */
class TimelinesTest {

    private static final Instant T0 = Instant.parse("2026-12-29T00:00:00Z");

    private static ScannedFile file(long id, long startMs) {
        return new ScannedFile(id, T0.plusMillis(startMs), T0, 1, new FileScan(FileScan.Damage.NONE, List.of(),
                TrackScan.EMPTY, TrackScan.EMPTY));
    }

    @Test
    void eachFileStartsFromItsOwnName() {
        List<TimelineEntry> timeline = Timelines.of(7, List.of(file(11, 0), file(12, 500_000), file(13, 560_000)),
                List.of(0L, 100_020_400L, 160_000_000L), 200_000);

        assertThat(timeline).extracting(TimelineEntry::getSequence).containsExactly(0, 1, 2);
        assertThat(timeline).extracting(TimelineEntry::getSegmentId).containsExactly(11L, 12L, 13L);
        assertThat(timeline).extracting(TimelineEntry::getVideoStartMs).containsExactly(0L, 100_020L, 160_000L);
        assertThat(timeline).extracting(TimelineEntry::getVideoEndMs).containsExactly(100_020L, 160_000L, 200_000L);
        assertThat(timeline).extracting(TimelineEntry::getStartedAt)
                .containsExactly(T0, T0.plusMillis(500_000), T0.plusMillis(560_000));
    }

    /** 병합이 앞을 잘라 결과가 파일의 중간에서 시작하면 그만큼 늦은 시각이다. */
    @Test
    void aTrimmedStartMovesTheClock() {
        assertThat(Timelines.of(7, List.of(file(11, 0)), List.of(-1_000_000L), 5_000)).singleElement()
                .satisfies(entry -> {
                    assertThat(entry.getVideoStartMs()).isZero();
                    assertThat(entry.getStartedAt()).isEqualTo(T0.plusSeconds(1));
                });
    }
}
