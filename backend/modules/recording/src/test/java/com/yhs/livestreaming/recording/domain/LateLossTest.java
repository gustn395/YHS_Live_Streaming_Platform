package com.yhs.livestreaming.recording.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.recording.domain.FileScan.Damage;
import com.yhs.livestreaming.recording.domain.RecordingGap.GapKind;
import com.yhs.livestreaming.recording.domain.TrackScan.Interval;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 공개한 뒤 늦게 온 파일로 확인한 유실(RC-T073, RC-D062). 시각은 T0부터의 초다. */
class LateLossTest {

    private static final Instant T0 = Instant.parse("2026-12-30T00:00:00Z");

    private final List<TimelineEntry> timeline = new ArrayList<>();
    private final List<RecordingGap> gaps = new ArrayList<>();

    private static Instant at(double second) {
        return T0.plusNanos(Math.round(second * 1_000) * 1_000_000);
    }

    /** 결과에 담긴 실제 시각의 범위. */
    private void published(double from, double to) {
        int i = timeline.size();
        long start = i * 1_000_000L;
        timeline.add(new TimelineEntry(1, i, i, start, start + Math.round((to - from) * 1_000), at(from)));
    }

    private void gap(MediaTrack track, GapKind kind, double from, double to) {
        gaps.add(new RecordingGap(1, track, kind, at(from), at(to)));
    }

    private static TrackScan track(double end, Interval... intervals) {
        return new TrackScan(1, 0, Math.round(end * 1_000_000), List.of(intervals), List.of(), 0, 0);
    }

    private LateLoss late(double from, double to) {
        return late(from, new FileScan(Damage.NONE, List.of(), track(to - from), track(to - from)));
    }

    private LateLoss late(double from, FileScan scan) {
        return LateLoss.of(1, timeline, gaps, new ScannedFile(9, at(from), at(from), 1, scan));
    }

    private static Duration total(LateLoss loss, MediaTrack track) {
        return loss.found().stream().filter(gap -> gap.getTrack() == track)
                .map(gap -> Duration.between(gap.getStartedAt(), gap.getEndedAt())).reduce(Duration.ZERO, Duration::plus);
    }

    @Test
    void onlyMoreThanFiveSecondsInARowIsALoss() {
        published(0, 100);
        assertThat(late(100, 105).exceeds()).isFalse();
        LateLoss loss = late(100, 105.001);
        assertThat(loss.exceeds()).isTrue();
        assertThat(loss.found()).hasSize(2).allMatch(gap -> gap.getKind() == GapKind.PUBLISHING);
    }

    /** 공개할 때 넘어간 유실과 합쳐 판정하고, 이어진 구간은 하나로 본다. */
    @Test
    void addsUpWithTheLossesThatWereAlreadyKnown() {
        published(0, 97);
        published(100, 200);
        gap(MediaTrack.VIDEO, GapKind.PUBLISHING, 97, 100);
        assertThat(late(200, 203).exceeds()).as("떨어진 3초 둘").isFalse();

        for (int i = 0; i < 7; i++) {
            gap(MediaTrack.VIDEO, GapKind.PUBLISHING, 300 + i * 10, 304 + i * 10);
        }
        assertThat(late(200, 202).exceeds()).as("28 + 3 + 2초").isTrue();

        gaps.clear();
        gap(MediaTrack.VIDEO, GapKind.PUBLISHING, 200, 203);
        assertThat(late(203, 206).exceeds()).as("이어진 6초").isTrue();
    }

    @Test
    void timeAlreadyRecordedAsLostIsCountedOnce() {
        published(0, 100);
        published(104, 200);
        gap(MediaTrack.VIDEO, GapKind.PUBLISHING, 100, 104);
        gap(MediaTrack.AUDIO, GapKind.PUBLISHING, 100, 104);
        LateLoss loss = late(100, 104);
        assertThat(loss.exceeds()).isFalse();
        assertThat(loss.found()).isEmpty();
    }

    /** 모름이던 시간은 늦은 파일이 송출을 증명하면 유실이 된다. */
    @Test
    void anUnknownGapBecomesConfirmed() {
        published(0, 100);
        published(120, 200);
        gap(MediaTrack.VIDEO, GapKind.UNKNOWN, 100, 120);
        LateLoss loss = late(102, 112);
        assertThat(loss.exceeds()).isTrue();
        assertThat(total(loss, MediaTrack.VIDEO)).isEqualTo(Duration.ofSeconds(10));
    }

    /** 정상 분할에서도 파일 이름의 시각은 앞 구간의 끝보다 조금 빠르다. */
    @Test
    void timeThatThePublishedVideoCoversIsNotLost() {
        published(0, 100);
        published(104, 200);
        LateLoss loss = late(98.4, 105);
        assertThat(total(loss, MediaTrack.VIDEO)).isEqualTo(Duration.ofSeconds(4));
        assertThat(loss.exceeds()).isFalse();
    }

    /** 한 경로는 한 번에 한 파일만 쓴다. 2초 넘게 겹치면 시계가 어긋난 것이라 어디가 빠졌는지 확인할 수 없다. */
    @Test
    void aSuspiciousClockProvesNothing() {
        published(0, 100);
        LateLoss loss = late(90, 130);
        assertThat(loss.exceeds()).isFalse();
        assertThat(loss.found()).isEmpty();
    }

    @Test
    void tracksAreJudgedSeparatelyAndOnlyWhatWasReceivedCounts() {
        published(0, 100);
        FileScan audioOnly = new FileScan(Damage.NONE, List.of(), TrackScan.EMPTY, track(6));
        assertThat(late(100, audioOnly).exceeds()).isTrue();
        assertThat(total(late(100, audioOnly), MediaTrack.VIDEO)).isZero();

        FileScan broken = new FileScan(Damage.NONE, List.of(), track(8, new Interval(3_000_000, 6_000_000)),
                TrackScan.EMPTY);
        assertThat(late(100, broken).exceeds()).as("3초와 2초만 받았다").isFalse();
        FileScan still = new FileScan(Damage.NONE, List.of(), track(6, new Interval(1_000_000, 2_900_000)),
                TrackScan.EMPTY);
        assertThat(late(100, still).exceeds()).as("정지 화면").isTrue();
    }
}
