package com.yhs.livestreaming.recording.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.recording.domain.FileScan.Damage;
import com.yhs.livestreaming.recording.domain.PublishObservation.Sighting;
import com.yhs.livestreaming.recording.domain.RecordingGap.GapKind;
import com.yhs.livestreaming.recording.domain.TrackScan.Interval;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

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
        return loss.found().stream().filter(gap -> gap.getTrack() == track && gap.getKind() == GapKind.PUBLISHING)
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

    // ---- 늦은 파일의 디코딩 손상 ----

    /** 깨진 데이터도 그때 송출이 있었다는 증거다. 공개한 정상 영상이 있는 시간은 빼고 센다. */
    @Test
    void damagedTimeProvesPublishingOnlyWhereNothingWasPublished() {
        published(0, 100);
        List<TrackScan.Interval> all = List.of(interval(0, 6.5));
        FileScan damaged = new FileScan(Damage.NONE, List.of(), track(6.5), track(6.5), all, List.of());
        LateLoss loss = late(98.5, damaged);
        assertThat(total(loss, MediaTrack.VIDEO)).as("공개한 1.5초는 뺀다").isEqualTo(Duration.ofSeconds(5));
        assertThat(loss.exceeds()).isFalse();
        assertThat(late(98.501, damaged).exceeds()).isTrue();
    }

    /** 같은 파일을 다시 판정해도 이미 남긴 시간은 더하지 않는다. */
    @Test
    void theSameLateFileAddsNothingTwice() {
        published(0, 100);
        FileScan damaged = new FileScan(Damage.NONE, List.of(), track(4), track(4), List.of(interval(1, 3)), List.of());
        LateLoss first = late(100, damaged);
        assertThat(total(first, MediaTrack.VIDEO)).isEqualTo(Duration.ofSeconds(4));
        gaps.addAll(first.found());
        assertThat(late(100, damaged).found()).isEmpty();
        assertThat(late(100, damaged).exceeds()).isFalse();
    }

    private static FileScan damagedVideo(TrackScan video, Interval... damage) {
        return new FileScan(Damage.NONE, List.of(), video, TrackScan.EMPTY, List.of(damage), List.of());
    }

    /** 손상에는 짧은 영상 간격의 예외가 없다(RC-D089 (4)). 같은 길이라도 손상이 아니면 지금처럼 세지 않는다. */
    @Test
    void shortDamageExtendsALossButAShortIntervalDoesNot() {
        published(0, 95);
        gap(MediaTrack.VIDEO, GapKind.PUBLISHING, 95, 99.8);
        assertThat(late(99.8, damagedVideo(track(0.2), interval(0, 0.2))).exceeds()).as("4.8 + 0.2초").isFalse();
        LateLoss over = late(99.8, damagedVideo(track(0.201), interval(0, 0.201)));
        assertThat(total(over, MediaTrack.VIDEO)).isEqualTo(Duration.ofMillis(201));
        assertThat(over.exceeds()).as("5.001초").isTrue();
        assertThat(late(99.8, damagedVideo(track(0.201))).found()).as("손상이 아니다").isEmpty();
        assertThat(total(late(99.8, damagedVideo(track(0.4), interval(0.1, 0.2))), MediaTrack.VIDEO))
                .as("손상된 부분만").isEqualTo(Duration.ofMillis(100));
    }

    @Test
    void shortDamageCountsTowardsThirtySeconds() {
        published(0, 100);
        for (int i = 0; i < 5; i++) {
            gap(MediaTrack.VIDEO, GapKind.PUBLISHING, 300 + i * 10, 305 + i * 10);
        }
        gap(MediaTrack.VIDEO, GapKind.PUBLISHING, 400, 404.7);
        assertThat(late(100, damagedVideo(track(0.3), interval(0, 0.3))).exceeds()).as("30.000초").isFalse();
        assertThat(late(100, damagedVideo(track(0.301), interval(0, 0.301))).exceeds()).as("30.001초").isTrue();

        // 짧은 손상이 쌓여 넘는 경우. 앞의 것이 기록돼 있어야 한다
        gaps.addAll(late(100, damagedVideo(track(0.3), interval(0, 0.3))).found());
        assertThat(late(200, damagedVideo(track(0.001), interval(0, 0.001))).exceeds()).as("30 + 0.001초").isTrue();
    }

    /** 손상 범위 안에서 패킷이 비어도 확인된 손상이다. 공개 전과 같게 세고, 겹친 시간은 한 번만 센다(RC-D089 (5)). */
    @Test
    void packetHolesInsideTheDamageAreCountedOnce() {
        published(0, 100);
        LateLoss five = late(100, damagedVideo(track(5, interval(1, 4)), interval(0.5, 4.5)));
        assertThat(total(five, MediaTrack.VIDEO)).isEqualTo(Duration.ofSeconds(5));
        assertThat(five.found()).as("빈 시간을 모름으로 또 남기지 않는다").singleElement();
        assertThat(five.exceeds()).isFalse();
        assertThat(late(100, damagedVideo(track(5.001, interval(1, 4)), interval(0.5, 4.5))).exceeds()).isTrue();

        LateLoss partly = late(100, damagedVideo(track(8, interval(2, 6)), interval(1, 3)));
        assertThat(total(partly, MediaTrack.VIDEO)).as("0~3초와 6~8초").isEqualTo(Duration.ofSeconds(5));
        assertThat(partly.found()).filteredOn(gap -> gap.getKind() == GapKind.UNKNOWN).singleElement()
                .matches(gap -> gap.getStartedAt().equals(at(103)) && gap.getEndedAt().equals(at(106)));

        FileScan audio = new FileScan(Damage.NONE, List.of(), TrackScan.EMPTY, track(4, interval(1, 3)), List.of(),
                List.of(interval(0.5, 3.5)));
        assertThat(total(late(100, audio), MediaTrack.AUDIO)).isEqualTo(Duration.ofSeconds(4));
    }

    /** 공개한 정상 영상이 있는 시간은 손상과 빈 시간이 겹쳐도 세지 않고, 다시 판정해도 쌓이지 않는다. */
    @Test
    void damageWithHolesSparesThePublishedVideoAndIsNotCountedTwice() {
        published(0, 100);
        published(103, 200);
        FileScan scan = damagedVideo(track(5, interval(1, 4)), interval(0, 5));
        LateLoss first = late(99, scan);
        assertThat(first.found()).singleElement().satisfies(gap -> {
            assertThat(gap.getStartedAt()).isEqualTo(at(100));
            assertThat(gap.getEndedAt()).isEqualTo(at(103));
        });
        gaps.addAll(first.found());
        for (int i = 0; i < 20; i++) {
            LateLoss again = late(99, scan);
            assertThat(again.found()).isEmpty();
            assertThat(again.exceeds()).isFalse();
        }

        FileScan brief = damagedVideo(track(0.2), interval(0, 0.2));
        LateLoss small = late(200, brief);
        assertThat(total(small, MediaTrack.VIDEO)).isEqualTo(Duration.ofMillis(200));
        gaps.addAll(small.found());
        assertThat(late(200, brief).found()).isEmpty();
    }

    /** 손상이 빈 시간의 일부만 덮고 남은 시간이 0.5초 이하여도, 나뉘어 온 파일을 한 유실로 잇는다. */
    @Test
    void theRestOfAHoleBesideDamageStillJoinsLateFiles() {
        published(0, 100);
        published(110, 200);
        FileScan scan = new FileScan(Damage.NONE, List.of(), TrackScan.EMPTY, track(4.5, interval(3.45, 4)), List.of(),
                List.of(interval(3.43, 3.55)));
        LateLoss first = late(100, scan);
        assertThat(total(first, MediaTrack.AUDIO)).isEqualTo(Duration.ofMillis(4_050));
        assertThat(first.exceeds()).isFalse();
        gaps.addAll(first.found());
        assertThat(late(100, scan).found()).isEmpty();
        assertThat(late(104.5, audio(0.95)).exceeds()).as("5.000초").isFalse();
        assertThat(late(104.5, audio(0.951)).exceeds()).as("5.001초").isTrue();
    }

    /** 손상에 닿은 영상 간격은 정지 화면이라고 볼 수 없다. 공개 전처럼 모름이고, 모름으로는 공개를 내리지 않는다(RC-D062 (1)). */
    @Test
    void anIntervalTouchingDamageIsNotConfirmed() {
        published(0, 100);
        LateLoss loss = late(100, damagedVideo(track(5.4, interval(1, 2.5)), interval(0.5, 1)));
        assertThat(total(loss, MediaTrack.VIDEO)).isEqualTo(Duration.ofMillis(3_900));
        assertThat(loss.found()).filteredOn(gap -> gap.getKind() == GapKind.UNKNOWN).singleElement()
                .matches(gap -> gap.getStartedAt().equals(at(101)) && gap.getEndedAt().equals(at(102.5)));
        assertThat(loss.exceeds()).isFalse();
        assertThat(late(100, damagedVideo(track(5.4, interval(1, 2.5)), interval(3, 3.5))).exceeds())
                .as("손상에서 떨어진 간격은 정지 화면이다").isTrue();
    }

    // ---- 음성의 짧은 공백과 나뉜 유실(RC-D041 (1)·(2)·(4)) ----

    private static Interval interval(double from, double to) {
        return new Interval(Math.round(from * 1_000_000), Math.round(to * 1_000_000));
    }

    /** 영상 없이 음성만 받은 파일. */
    private static FileScan audio(double end, List<Interval> gaps, List<Interval> shortLosses) {
        return new FileScan(Damage.NONE, List.of(), TrackScan.EMPTY,
                new TrackScan(1, 0, Math.round(end * 1_000_000), gaps, shortLosses, 0, 0));
    }

    private static FileScan audio(double end, Interval... shortLosses) {
        return audio(end, List.of(), List.of(shortLosses));
    }

    /** 0.5초까지는 음성만 남기고, 넘으면 영상도 남긴다. */
    @Test
    void keepsShortLossesOfTheAudioOnly() {
        published(0, 100);
        published(100.5, 200);
        LateLoss half = late(100, 100.5);
        assertThat(total(half, MediaTrack.AUDIO)).isEqualTo(Duration.ofMillis(500));
        assertThat(total(half, MediaTrack.VIDEO)).isZero();
        assertThat(half.exceeds()).isFalse();

        timeline.clear();
        published(0, 100);
        published(100.501, 200);
        assertThat(total(late(100, 100.501), MediaTrack.VIDEO)).isEqualTo(Duration.ofMillis(501));
    }

    @Test
    void shortAudioLossesCountTowardsThirtySeconds() {
        published(0, 100);
        published(100.5, 200);
        for (int i = 0; i < 5; i++) {
            gap(MediaTrack.AUDIO, GapKind.PUBLISHING, 300 + i * 10, 305 + i * 10);
        }
        gap(MediaTrack.AUDIO, GapKind.PUBLISHING, 400, 404.5);
        assertThat(late(100, 100.5).exceeds()).as("29.5 + 0.5초").isFalse();
        gap(MediaTrack.AUDIO, GapKind.PUBLISHING, 500, 500.001);
        assertThat(late(100, 100.5).exceeds()).as("30.001초").isTrue();
        gaps.addAll(late(100, 100.5).found());
        assertThat(late(100, 100.5).found()).as("같은 시간을 다시 세지 않는다").isEmpty();
    }

    /** 음성이 빠진 시간은 송출을 확인한 시간이 아니지만, 앞뒤를 다른 유실로 만들지도 않는다. */
    @Test
    void shortHolesAreNotCountedAndDoNotSplitALoss() {
        published(0, 100);
        LateLoss five = late(100, audio(5.2, interval(1, 1.1), interval(3, 3.1)));
        assertThat(total(five, MediaTrack.AUDIO)).isEqualTo(Duration.ofSeconds(5));
        assertThat(five.exceeds()).as("확인된 5.000초").isFalse();
        assertThat(late(100, audio(5.201, interval(1, 1.1), interval(3, 3.1))).exceeds()).as("5.001초").isTrue();
        assertThat(late(100, audio(10, interval(4, 4.1), interval(8, 8.1))).exceeds()).as("모든 조각이 5초 이하").isTrue();
    }

    /** 0.5초를 넘는 공백을 사이에 두어도 공개한 영상에 없는 같은 구간이면 확인된 시간을 더한다. */
    @Test
    void longHolesDoNotSplitALossEither() {
        published(0, 100);
        assertThat(late(100, audio(8, List.of(interval(2.5, 5.5)), List.of())).exceeds()).as("5.000초").isFalse();
        assertThat(late(100, audio(8.001, List.of(interval(2.5, 5.5)), List.of())).exceeds()).as("5.001초").isTrue();
        FileScan video = new FileScan(Damage.NONE, List.of(), track(11, interval(4, 7)), TrackScan.EMPTY);
        assertThat(late(100, video).exceeds()).as("영상 4 + 4초").isTrue();
    }

    /** 확인하지 못했다고 기록한 시간도 같은 유실 구간의 일부다. 송출이 없던 시간은 아니다. */
    @Test
    void aRecordedGapJoinsLossesOnlyWhenItMayHaveBeenPublishing() {
        published(0, 100);
        published(107, 200);
        gap(MediaTrack.VIDEO, GapKind.PUBLISHING, 100, 103);
        gap(MediaTrack.VIDEO, GapKind.UNKNOWN, 103, 104);
        gap(MediaTrack.VIDEO, GapKind.UNKNOWN, 104, 107);
        assertThat(late(104, 107).exceeds()).as("3 + 3초").isTrue();

        gaps.remove(1);
        gap(MediaTrack.VIDEO, GapKind.NOT_PUBLISHING, 103, 104);
        assertThat(late(104, 107).exceeds()).isFalse();
    }

    /** 공개한 영상에 있는 시간을 사이에 둔 유실은 아무리 가까워도 따로 본다. */
    @Test
    void lossesOnBothSidesOfThePublishedVideoStayApart() {
        published(0, 100);
        published(103, 103.4);
        published(106.4, 200);
        LateLoss loss = late(100, 106.4);
        assertThat(total(loss, MediaTrack.VIDEO)).isEqualTo(Duration.ofSeconds(6));
        assertThat(loss.exceeds()).isFalse();
    }

    /** 근거 없이 멀리 떨어진 늦은 파일을 한 유실로 보지 않는다. 0.5초까지는 파일이 바뀌며 생긴 틈으로 본다. */
    @Test
    void lateFilesJoinOnlyWhenTheyAreAdjacent() {
        published(0, 100);
        gaps.addAll(late(100, 103).found());
        assertThat(late(103.5, 106.5).exceeds()).isTrue();
        assertThat(late(103.501, 106.501).exceeds()).isFalse();
    }

    /** 앞선 늦은 파일 안의 공백을 모름으로 남겨, 파일이 어떻게 나뉘어 와도 판정이 같다. */
    @Test
    void aLossSplitOverLateFilesIsJudgedLikeOneFile() {
        published(0, 100);
        assertThat(late(100, audio(8.2, List.of(interval(2.5, 5.5)), List.of())).exceeds()).isTrue();

        LateLoss first = late(100, audio(8, List.of(interval(2.5, 5.5)), List.of()));
        assertThat(first.exceeds()).as("5.000초").isFalse();
        assertThat(first.found()).filteredOn(gap -> gap.getKind() == GapKind.UNKNOWN).singleElement()
                .satisfies(gap -> {
                    assertThat(gap.getStartedAt()).isEqualTo(at(102.5));
                    assertThat(gap.getEndedAt()).isEqualTo(at(105.5));
                });
        gaps.addAll(first.found());
        assertThat(late(108, audio(0.2)).exceeds()).as("5.200초").isTrue();
        assertThat(late(100, audio(8, List.of(interval(2.5, 5.5)), List.of())).found()).as("다시 남기지 않는다").isEmpty();
    }

    /** 0.5초 이하의 무송출은 행으로 남지 않는다. 공개할 때 판정한 범위에서 설명되지 않는 틈은 그것이므로 잇지 않는다. */
    @Test
    void aShortUnrecordedPauseBetweenRecordedGapsKeepsLossesApart() {
        published(0, 100);
        published(106.4, 200);
        gap(MediaTrack.VIDEO, GapKind.UNKNOWN, 100, 103);
        gap(MediaTrack.VIDEO, GapKind.UNKNOWN, 103.4, 106.4);
        gaps.addAll(late(100, 103).found());
        assertThat(late(103.4, 106.4).exceeds()).isFalse();
    }

    /**
     * 음성이 a초 빠지고, 모르는 시간이 hole초 이어진 뒤, 다시 b초 빠진 녹화를 공개 전의 판정과 늦은 파일의 판정에 똑같이 넣는다.
     *
     * @param included 가운데 시간이 공개한 영상에 있는지
     */
    @ParameterizedTest
    @CsvSource({"2.5, 0.1, 2.5, false, false", "2.5, 0.1, 2.501, false, true", "2.5, 0.5, 2.501, false, true",
            "2.5, 0.501, 2.5, false, false", "2.5, 0.501, 2.501, false, true", "4, 1.9, 4, false, true",
            "4, 3, 4, false, true", "5, 0.1, 5, true, false", "5.001, 0.1, 1, true, true", "4, 1.9, 4, true, false"})
    void aSingleLossIsJudgedAsBeforeThePublication(double a, double hole, double b, boolean included, boolean lost) {
        TrackScan middle = included ? track(hole) : new TrackScan(1, Math.round(hole * 1_000_000),
                Math.round(hole * 1_000_000), List.of(), List.of(), 0, 0);
        double end = 100 + a + hole + b;
        List<ScannedFile> files = List.of(judged(0, 100, track(100)), judged(100, a, TrackScan.EMPTY),
                judged(100 + a, hole, middle), judged(100 + a + hole, b, TrackScan.EMPTY),
                judged(end, 100, track(100)));
        PublishObservation audible = PublishObservation.first(1, new Sighting("a", T0, true, 100, T0));
        HoldReason before = RecordingJudge.judge(1, files, List.of(audible), null).hold();
        assertThat(before == HoldReason.LOST).as("공개 전").isEqualTo(lost);

        published(0, 100);
        if (included) {
            published(100 + a, 100 + a + hole);
        }
        published(end, end + 100);
        List<Interval> holes = List.of(interval(a, a + hole));
        FileScan scan = hole > 0.5 ? audio(a + hole + b, holes, List.of()) : audio(a + hole + b, List.of(), holes);
        assertThat(late(100, scan).exceeds()).as("공개 뒤").isEqualTo(lost);
    }

    private static ScannedFile judged(double from, double length, TrackScan audio) {
        return new ScannedFile(1, at(from), at(from + length), 1,
                new FileScan(Damage.NONE, List.of(), track(length), audio));
    }
}
