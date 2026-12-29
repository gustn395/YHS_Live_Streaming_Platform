package com.yhs.livestreaming.recording.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.yhs.livestreaming.recording.domain.FileScan.Damage;
import com.yhs.livestreaming.recording.domain.FileScan.TrackFormat;
import com.yhs.livestreaming.recording.domain.PublishObservation.Reception;
import com.yhs.livestreaming.recording.domain.PublishObservation.Sighting;
import com.yhs.livestreaming.recording.domain.RecordingGap.GapKind;
import com.yhs.livestreaming.recording.domain.RecordingJudge.Judgement;
import com.yhs.livestreaming.recording.domain.TrackScan.Interval;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;

/** 공백과 보류 판정(RC-T015·RC-T057). 시각은 방송 기준 시각에서 센 초다. */
class RecordingJudgeTest {

    private static final Instant T0 = Instant.parse("2026-12-29T00:00:00Z");
    private static final TrackFormat VIDEO = new TrackFormat(MediaTrack.VIDEO, "h264", "");
    private static final TrackFormat AUDIO = new TrackFormat(MediaTrack.AUDIO, "opus", "48000/2");

    private final List<ScannedFile> files = new ArrayList<>();
    private final List<PublishObservation> rows = new ArrayList<>();
    private Instant stopRequestedAt;

    private static Instant at(double second) {
        return T0.plusNanos(Math.round(second * 1_000_000) * 1_000);
    }

    private static long micros(double seconds) {
        return Math.round(seconds * 1_000_000);
    }

    private static TrackScan track(double from, double to, Interval... intervals) {
        return new TrackScan(1, micros(from), micros(to), List.of(intervals), 0);
    }

    private static Interval interval(double from, double to) {
        return new Interval(micros(from), micros(to));
    }

    private void file(double from, double to) {
        file(from, to, track(0, to - from), track(0, to - from));
    }

    private void file(double from, double to, TrackScan video, TrackScan audio) {
        List<TrackFormat> formats = audio.isEmpty() ? List.of(VIDEO) : List.of(AUDIO, VIDEO);
        file(from, to, new FileScan(Damage.NONE, formats, video, audio));
    }

    private void file(double from, double to, FileScan scan) {
        files.add(new ScannedFile(files.size() + 1, at(from), at(to), 1_000, scan));
    }

    /** 10초마다 본다. 연결이 없으면 null이다. */
    private void see(int second, String connection, double available, long bytes, boolean audio) {
        PublishObservation last = rows.isEmpty() ? null : rows.get(rows.size() - 1);
        if (connection == null) {
            if (last == null || !last.isOpen()) {
                rows.add(PublishObservation.absent(1, at(second)));
            } else if (last.getReception() == Reception.ABSENT) {
                last.stillAbsent(at(second)).ifPresent(rows::add);
            } else {
                last.disappear(at(second), T0.minusSeconds(60));
                rows.add(PublishObservation.absent(1, at(second)));
            }
            return;
        }
        Sighting sighting = new Sighting(connection, at(available), audio, bytes, at(second));
        if (last == null || !last.isOpen()) {
            rows.add(PublishObservation.first(1, sighting));
        } else {
            last.next(sighting, T0.minusSeconds(60)).ifPresent(rows::add);
        }
    }

    /** from부터 to까지 수신량이 늘며 보인다. */
    private void receiving(String connection, double available, int from, int to) {
        LongStream.rangeClosed(from / 10, to / 10).forEach(i -> see((int) i * 10, connection, available, i * 100, true));
    }

    private void absent(int from, int to) {
        for (int second = from; second <= to; second += 10) {
            see(second, null, 0, 0, false);
        }
    }

    private Judgement judge() {
        return RecordingJudge.judge(1, files, rows, stopRequestedAt);
    }

    private HoldReason hold() {
        return judge().hold();
    }

    // 파일 사이

    @Test
    void aCompleteRecordingPasses() {
        file(0, 600);
        receiving("a", 0, 0, 600);
        absent(610, 620);
        assertThat(hold()).isNull();
        assertThat(judge().gaps()).isEmpty();
        assertThat(judge().audioObserved()).isTrue();
    }

    @Test
    void missingObservationsAloneDoNotHold() {
        file(0, 600);
        file(600.002, 1200);
        assertThat(hold()).isNull();
        assertThat(judge().audioObserved()).isFalse();
    }

    @Test
    void fiveSecondsPassAndMoreIsUndetermined() {
        file(0, 100);
        file(105, 200);
        assertThat(hold()).isNull();
        assertThat(judge().gaps()).hasSize(2).allMatch(gap -> gap.getKind() == GapKind.UNKNOWN);

        files.remove(1);
        file(105.001, 200);
        assertThat(hold()).isEqualTo(HoldReason.UNDETERMINED);
    }

    @Test
    void thirtySecondsInTotalPassAndMoreDoesNot() {
        for (int i = 0; i < 7; i++) {
            file(i * 100, i * 100 + 95);
        }
        assertThat(hold()).as("공백 6개, 30초").isNull();
        file(699.999, 800);
        assertThat(hold()).as("4.999초를 더함").isEqualTo(HoldReason.UNDETERMINED);
    }

    /** 연결 직후 파일이 생기기 전과 파일의 첫 키프레임 전은 이어진 한 공백이다(실측에서 두 행으로 나뉘었다). */
    @Test
    void adjoiningGapsOfTheSameKindAreOne() {
        file(0.3, 20, track(1, 19.7), track(0, 19.7));
        receiving("a", 0, 10, 20);
        absent(30, 30);
        assertThat(judge().gaps()).filteredOn(gap -> gap.getTrack() == MediaTrack.VIDEO).singleElement()
                .satisfies(gap -> {
                    assertThat(gap.getStartedAt()).isEqualTo(at(0));
                    assertThat(gap.getEndedAt()).isEqualTo(at(1.3));
                });
    }

    /** 끝이 잘린 파일의 마지막 간격은 손상된 자리라 정지 화면 기준을 쓰지 않는다(RC-D047 (2)). */
    @Test
    void theCutEndOfADamagedFileIsNotAStillScreen() {
        TrackScan video = track(0, 18.1);
        TrackScan audio = track(0, 20);
        file(0, 20, new FileScan(Damage.TAIL, List.of(AUDIO, VIDEO), video, audio));
        assertThat(judge().gaps()).singleElement().matches(gap -> gap.getStartedAt().equals(at(18.1)));
        files.clear();
        file(0, 20, new FileScan(Damage.NONE, List.of(AUDIO, VIDEO), video, audio));
        assertThat(judge().gaps()).isEmpty();
    }

    @Test
    void sumsShortAudioLosses() {
        TrackScan audio = new TrackScan(1, 0, micros(20), List.of(), micros(1.5));
        file(0, 20, track(0, 20), audio);
        file(20, 40, track(0, 20), audio);
        assertThat(judge().shortAudioLossMs()).isEqualTo(3_000);
        file(40.4, 60.4, track(0, 20), audio);
        assertThat(judge().shortAudioLossMs()).as("파일 사이의 0.4초도 더한다").isEqualTo(4_900);
    }

    @Test
    void aGapWhilePublishingIsLost() {
        file(0, 100);
        file(160, 300);
        receiving("a", 0, 0, 300);
        absent(310, 310);
        assertThat(hold()).isEqualTo(HoldReason.LOST);
        assertThat(judge().gaps()).extracting(RecordingGap::getKind).contains(GapKind.PUBLISHING, GapKind.UNKNOWN);
    }

    @Test
    void aReconnectionIsNotAGap() {
        file(0, 100);
        file(250.5, 400);
        receiving("a", 0, 0, 90);
        absent(110, 240);
        receiving("b", 250, 260, 400);
        absent(410, 410);
        assertThat(hold()).isNull();
        assertThat(judge().gaps()).allMatch(gap -> gap.getKind() == GapKind.NOT_PUBLISHING)
                .allMatch(gap -> gap.getEndedAt().equals(at(250)));
    }

    @Test
    void aBlindPeriodBetweenConnectionsIsUndetermined() {
        file(0, 100);
        file(250.5, 400);
        receiving("a", 0, 0, 90);
        absent(110, 120);
        receiving("b", 250, 260, 400);
        absent(410, 410);
        assertThat(hold()).as("120초부터 250초까지 보지 못했다").isEqualTo(HoldReason.UNDETERMINED);
    }

    @Test
    void aConnectionThatWasNeverRecordedIsLost() {
        file(0, 100);
        receiving("a", 0, 0, 90);
        absent(110, 110);
        receiving("b", 115, 120, 300);
        absent(310, 310);
        assertThat(hold()).isEqualTo(HoldReason.LOST);
    }

    @Test
    void lostBeginningCountsFromTheStartOfPublishing() {
        receiving("a", 0, 0, 100);
        absent(110, 110);
        file(3, 100, track(2, 97), track(0, 97));
        assertThat(hold()).as("영상 앞 5초").isNull();
        files.clear();
        file(3, 100, track(2.001, 97), track(0, 97));
        assertThat(hold()).isEqualTo(HoldReason.UNDETERMINED);
    }

    // 송출 종료(RC-D048)

    @Test
    void aKilledConnectionEndsAtItsLastIncrease() {
        file(0, 97);
        receiving("a", 0, 0, 100);
        for (int second = 110; second <= 130; second += 10) {
            see(second, "a", 0, 1000, true);
        }
        absent(140, 140);
        assertThat(hold()).as("파일 끝에서 43초 뒤에 사라졌지만 수신은 90~100초에 끝났다").isNull();
    }

    @Test
    void withoutAnEstimateTheEndMustBeConfirmedWithinThirtySeconds() {
        file(0, 100);
        see(0, "a", 0, 100, true);
        absent(130, 130);
        assertThat(hold()).as("정확히 30초").isNull();
        rows.clear();
        see(0, "a", 0, 100, true);
        absent(131, 131);
        assertThat(hold()).isEqualTo(HoldReason.UNDETERMINED);
    }

    @Test
    void aWideLastIncreaseIsNotAnEstimate() {
        file(0, 97);
        see(80, "a", 0, 100, true);
        see(96, "a", 0, 200, true);
        for (int second = 106; second <= 126; second += 10) {
            see(second, "a", 0, 200, true);
        }
        absent(136, 136);
        assertThat(hold()).as("마지막 증가의 간격이 16초다").isEqualTo(HoldReason.UNDETERMINED);
        rows.clear();
        see(81, "a", 0, 100, true);
        see(96, "a", 0, 200, true);
        for (int second = 106; second <= 126; second += 10) {
            see(second, "a", 0, 200, true);
        }
        absent(136, 136);
        assertThat(hold()).as("정확히 15초").isNull();
    }

    @Test
    void aRestartedMediaServerIsNotAnEstimate() {
        file(0, 97);
        receiving("a", 0, 0, 100);
        see(110, "a", 0, 1000, true);
        see(120, "a", 0, 1000, true);
        rows.get(rows.size() - 1).disappear(at(130), at(125));
        assertThat(hold()).isEqualTo(HoldReason.UNDETERMINED);
    }

    @Test
    void publishingAfterTheFileEndedIsLostEvenIfTheConnectionEndedCleanly() {
        file(0, 100);
        receiving("a", 0, 0, 700);
        absent(710, 710);
        assertThat(hold()).isEqualTo(HoldReason.LOST);
    }

    @Test
    void anEarlierFileEndThanTheEstimateIsAGap() {
        file(0, 60);
        receiving("a", 0, 0, 100);
        see(110, "a", 0, 1000, true);
        absent(120, 120);
        assertThat(judge().gaps()).filteredOn(gap -> gap.getTrack() == MediaTrack.VIDEO)
                .extracting(RecordingGap::getKind, RecordingGap::getStartedAt, RecordingGap::getEndedAt)
                .containsExactly(tuple(GapKind.UNKNOWN, at(60), at(75)),
                        tuple(GapKind.PUBLISHING, at(75), at(90)));
        assertThat(hold()).isEqualTo(HoldReason.LOST);
    }

    /** 멈춘 시간과 그 앞뒤 구간은 종료도 무송출도 아니다. */
    @Test
    void aStallThatResumesIsUnknown() {
        file(0, 41);
        file(63, 100);
        receiving("a", 0, 0, 40);
        see(50, "a", 0, 400, true);
        see(60, "a", 0, 400, true);
        receiving("a", 0, 70, 100);
        absent(110, 110);
        assertThat(judge().gaps()).isNotEmpty().allMatch(gap -> gap.getKind() == GapKind.UNKNOWN);
        assertThat(hold()).isEqualTo(HoldReason.UNDETERMINED);
    }

    @Test
    void timeAfterAPolicyStopIsNotAGap() {
        file(0, 100);
        receiving("a", 0, 0, 700);
        absent(710, 710);
        stopRequestedAt = at(99);
        assertThat(hold()).isNull();
    }

    // 파일 안(RC-D047)

    private static Interval[] intervals(int count, double length) {
        Interval[] intervals = new Interval[count];
        for (int i = 0; i < count; i++) {
            intervals[i] = interval(i * 10, i * 10 + length);
        }
        return intervals;
    }

    @Test
    void aStillScreenPassesWhileAudioContinues() {
        file(0, 600, track(0, 600, intervals(60, 2)), track(0, 600));
        assertThat(hold()).isNull();
        assertThat(judge().gaps()).isEmpty();
        assertThat(judge().videoIntervalMs()).isEqualTo(120_000);

        files.clear();
        file(0, 600, track(0, 600, intervals(15, 2.001)), track(0, 600));
        assertThat(hold()).as("2.001초는 전체를 센다. 30.015초").isEqualTo(HoldReason.UNDETERMINED);
        assertThat(judge().gaps()).hasSize(15);
        files.clear();
        file(0, 600, track(0, 600, intervals(14, 2.001)), track(0, 600));
        assertThat(hold()).isNull();
    }

    @Test
    void theHalfSecondRuleAppliesWhereAudioAlsoBreaks() {
        file(0, 600, track(0, 600, intervals(31, 1)), track(0, 600, interval(0.2, 0.8)));
        assertThat(judge().gaps()).filteredOn(gap -> gap.getTrack() == MediaTrack.VIDEO).hasSize(1);
        files.clear();
        file(0, 600, track(0, 600, intervals(31, 1)), track(0, 600, intervals(31, 0.9)));
        assertThat(hold()).isEqualTo(HoldReason.UNDETERMINED);
    }

    @Test
    void aStillScreenWithoutAudioPassesUnlessAudioWasObserved() {
        file(0, 600, track(0, 600, intervals(60, 1.02)), TrackScan.EMPTY);
        assertThat(hold()).as("관찰 기록이 없다").isNull();
        for (int second = 0; second <= 600; second += 10) {
            see(second, "a", 0, second, false);
        }
        absent(610, 610);
        assertThat(hold()).as("음성 없는 송출").isNull();
        rows.clear();
        receiving("a", 0, 0, 600);
        absent(610, 610);
        assertThat(hold()).as("송출에는 음성이 있었다").isEqualTo(HoldReason.LOST);
    }

    @Test
    void videoThatStopsBeforeTheFileEndsIsAGap() {
        file(0, 100, track(0, 94), track(0, 100));
        assertThat(hold()).isEqualTo(HoldReason.UNDETERMINED);
        files.clear();
        file(0, 100, track(0, 98), track(0, 100));
        assertThat(judge().gaps()).isEmpty();
    }

    @Test
    void shortAudioLossesAddUp() {
        file(0, 600, track(0, 600), new TrackScan(1, 0, micros(600), List.of(), micros(30)));
        assertThat(hold()).isNull();
        files.clear();
        file(0, 600, track(0, 600), new TrackScan(1, 0, micros(600), List.of(), micros(30.001)));
        assertThat(hold()).isEqualTo(HoldReason.UNDETERMINED);
    }

    // 트랙 구성

    @Test
    void mixedTracksCannotBeMergedEvenIfTheAudioLossIsShort() {
        file(0, 100);
        file(100, 103, track(0, 3), TrackScan.EMPTY);
        assertThat(hold()).as("근거 없이 섞임").isEqualTo(HoldReason.UNSUPPORTED_TRACKS);
        receiving("a", 0, 0, 100);
        absent(110, 110);
        assertThat(hold()).as("음성 유실 3초").isEqualTo(HoldReason.UNSUPPORTED_TRACKS);
        file(103, 200, track(0, 97), TrackScan.EMPTY);
        rows.clear();
        receiving("a", 0, 0, 200);
        absent(210, 210);
        assertThat(hold()).as("음성 유실 100초").isEqualTo(HoldReason.LOST);
    }

    @Test
    void differentOrderOrFormatIsUnsupported() {
        file(0, 100);
        file(100, 200, new FileScan(Damage.NONE, List.of(VIDEO, AUDIO), track(0, 100), track(0, 100)));
        assertThat(hold()).isEqualTo(HoldReason.UNSUPPORTED_TRACKS);
        files.remove(1);
        file(100, 200, new FileScan(Damage.NONE, List.of(new TrackFormat(MediaTrack.AUDIO, "opus", "48000/1"), VIDEO),
                track(0, 100), track(0, 100)));
        assertThat(hold()).isEqualTo(HoldReason.UNSUPPORTED_TRACKS);
    }

    /** 녹화기가 다시 시작하며 남긴 영상 없는 파일은 병합하지 않는다. 형식도 비교하지 않는다. */
    @Test
    void aFileWithoutVideoIsLeftOut() {
        file(0, 0.3, new FileScan(Damage.NONE, List.of(AUDIO), TrackScan.EMPTY, track(0, 0.3)));
        file(2.3, 100);
        assertThat(hold()).isNull();
        assertThat(judge().merged()).extracting(ScannedFile::segmentId).containsExactly(2L);
        files.remove(1);
        assertThat(hold()).as("영상이 하나도 없다").isEqualTo(HoldReason.UNDETERMINED);
    }

    // 손상과 시계

    @Test
    void damageInTheMiddleIsLostButATruncatedTailIsAGapAtTheEnd() {
        file(0, 100, new FileScan(Damage.TAIL, List.of(AUDIO, VIDEO), track(0, 99), track(0, 99.5)));
        assertThat(hold()).isNull();
        file(100, 200, new FileScan(Damage.BROKEN, List.of(AUDIO, VIDEO), track(0, 100), track(0, 100)));
        assertThat(hold()).isEqualTo(HoldReason.LOST);
    }

    @Test
    void aClockThatWentBackIsUndetermined() {
        file(0, 100);
        file(98, 200);
        assertThat(hold()).as("정확히 2초 겹침").isNull();
        files.remove(1);
        file(97.999, 200);
        assertThat(hold()).isEqualTo(HoldReason.UNDETERMINED);

        files.clear();
        file(0, 100);
        files.add(new ScannedFile(2, at(100), at(99), 1_000,
                new FileScan(Damage.NONE, List.of(AUDIO, VIDEO), track(0, 1), track(0, 1))));
        assertThat(hold()).as("수정 시각의 순서가 다르다").isEqualTo(HoldReason.UNDETERMINED);
    }
}
