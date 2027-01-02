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
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.LongStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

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
        return new TrackScan(1, micros(from), micros(to), List.of(intervals), List.of(), 0, 0);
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
        TrackScan audio = packets(20, interval(1, 1.4), interval(5, 5.4), interval(9, 9.4), interval(13, 13.3));
        file(0, 20, track(0, 20), audio);
        file(20, 40, track(0, 20), audio);
        assertThat(judge().shortAudioLossMs()).isEqualTo(3_000);
        file(40.4, 60.4, track(0, 20), audio);
        assertThat(judge().shortAudioLossMs()).as("파일 사이의 0.4초도 더한다").isEqualTo(4_900);
    }

    /** 위치를 적지 못한 공백은 모두 중지 뒤의 것임이 분명할 때만 뺀다. */
    @Test
    void unplacedLossesCountUnlessTheStopCameFirst() {
        file(0, 600, track(0, 600), new TrackScan(1, 0, micros(600), List.of(), List.of(interval(100, 100.1)), micros(40), micros(100.1)));
        assertThat(hold()).isEqualTo(HoldReason.UNDETERMINED);
        assertThat(judge().shortAudioLossMs()).isEqualTo(40_100);
        stopRequestedAt = at(100.1);
        assertThat(hold()).isNull();
        stopRequestedAt = at(100.101);
        assertThat(hold()).as("중지 뒤의 것이 섞였을 수 있어도 모두 센다").isEqualTo(HoldReason.UNDETERMINED);
    }

    /** 20ms 패킷으로 이어지다 정한 곳에서만 빠지는 음성. */
    private static TrackScan packets(double seconds, Interval... lost) {
        TrackScanner scanner = new TrackScanner(MediaTrack.AUDIO);
        for (long at = 0; at < micros(seconds); at += 20_000) {
            Interval packet = new Interval(at, at + 20_000);
            if (Stream.of(lost).noneMatch(packet::overlaps)) {
                scanner.add(at, 20_000, true);
            }
        }
        return scanner.finish();
    }

    /** 겹친 파일이 메운 음성은 유실이 아니고, 함께 빠진 시간은 한 번만 센다(RC-D041 (2)). */
    @Test
    void anAudioLossIsCountedOnceAndOnlyWhereNoFileHasIt() {
        file(0, 20, track(0, 20), packets(20, interval(19, 19.1)));
        file(18.5, 40, track(0, 21.5), track(0, 21.5));
        assertThat(judge().shortAudioLossMs()).as("뒤 파일에 그 음성이 있다").isZero();
        files.remove(1);
        file(18.5, 40, track(0, 21.5), packets(21.5, interval(0.54, 0.64)));
        assertThat(judge().shortAudioLossMs()).as("19.04초부터 19.1초까지만 둘 다 없다").isEqualTo(60);
        assertThat(judge().gaps()).isEmpty();
    }

    @Test
    void aLossAtTheVeryBeginningIsJudgedToo() {
        file(0, 20, track(0, 20), packets(20, interval(0.02, 0.12)));
        stopRequestedAt = at(20);
        assertThat(judge().shortAudioLossMs()).isEqualTo(100);
        assertThat(hold()).isNull();
    }

    /** 파일 끝에서 이어진 짧은 공백들은 실제로는 한 공백이다. */
    @Test
    void adjoiningShortLossesAreJudgedAsOneGap() {
        file(0, 20, track(0, 20), packets(20, interval(19.7, 20)));
        file(20.3, 40, track(0, 19.7), track(0, 19.7));
        assertThat(judge().gaps()).singleElement().satisfies(gap -> {
            assertThat(gap.getTrack()).isEqualTo(MediaTrack.AUDIO);
            assertThat(gap.getStartedAt()).isEqualTo(at(19.7));
            assertThat(gap.getEndedAt()).isEqualTo(at(20.3));
        });
        assertThat(judge().shortAudioLossMs()).isZero();
    }

    @Test
    void shortAudioLossesOfThirtySecondsPassAndMoreDoesNot() {
        List<Interval> lost = new ArrayList<>(LongStream.range(0, 300).mapToObj(i -> interval(i * 2 + 1, i * 2 + 1.1)).toList());
        file(0, 700, track(0, 700), packets(700, lost.toArray(Interval[]::new)));
        assertThat(judge().shortAudioLossMs()).isEqualTo(30_000);
        assertThat(hold()).isNull();
        lost.add(interval(650, 650.02));
        files.clear();
        file(0, 700, track(0, 700), packets(700, lost.toArray(Interval[]::new)));
        assertThat(hold()).isEqualTo(HoldReason.UNDETERMINED);
    }

    /** 밀리초로 떨어지지 않는 패킷이 하나씩 빠져 모두 더하면 total이 된다. 마지막 하나로 나머지를 맞춘다. */
    private static TrackScan singleLosses(double packet, long total) {
        int count = (int) (total / packet);
        double extra = total - count * packet;
        TrackScanner scanner = new TrackScanner(MediaTrack.AUDIO);
        for (int i = 0; i < 40_000; i++) {
            if (i % 20 != 10 || i / 20 >= count) {
                scanner.add(Math.round(i * packet + (i > (count - 1) * 20 + 10 ? extra : 0)), Math.round(packet), true);
            }
        }
        return scanner.finish();
    }

    @Test
    void thirtySecondsOfFractionalPacketsAreJudgedExactly() {
        for (double packet : new double[]{21_333.333, 22_500}) {
            for (long total : new long[]{29_900_000, 29_999_000, 30_000_000, 30_001_000}) {
                if (packet != 22_500 && total == 30_000_000) {
                    continue; // 시각이 마이크로초로 반올림돼 있어 정확히 같은 입력을 만들 수 없다
                }
                files.clear();
                TrackScan audio = singleLosses(packet, total);
                double end = audio.endMicros() / 1_000_000.0;
                file(0, end, track(0, end), audio);
                Judgement judgement = judge();
                assertThat(judgement.hold()).as("패킷 %s, 합계 %d", packet, total)
                        .isEqualTo(total > 30_000_000 ? HoldReason.UNDETERMINED : null);
                assertThat(judgement.shortAudioLossMs()).isBetween(total / 1_000 - 1, total / 1_000 + 1);
            }
        }
    }

    /** 20초 파일의 영상 간격 하나가 공백으로 세졌는지. */
    private boolean isVideoGap(Interval still, TrackScan audio) {
        files.clear();
        file(0, 20, track(0, 20, still), audio);
        boolean gap = judge().gaps().stream().anyMatch(found -> found.getTrack() == MediaTrack.VIDEO);
        assertThat(judge().videoIntervalMs()).isEqualTo(gap ? 0 : (still.end() - still.start()) / 1_000);
        return gap;
    }

    /** 2초 기준은 영상 간격 전체에서 음성이 이어질 때만 쓴다(RC-D047 (2)). 0.5초 이하의 음성 공백은 끊긴 것으로 보지 않는다. */
    @Test
    void aStillScreenNeedsAudioThroughoutTheInterval() {
        Interval beginning = interval(0, 1.5);
        assertThat(isVideoGap(beginning, track(0, 20))).as("음성이 이어진다").isFalse();
        assertThat(isVideoGap(beginning, track(3, 20))).as("첫 음성보다 앞").isTrue();
        assertThat(isVideoGap(beginning, track(1.4, 20))).as("도중에 음성이 시작").isTrue();
        assertThat(isVideoGap(interval(1, 2.5), track(1.4, 20))).as("파일 중간의 간격 도중에 음성이 시작").isTrue();
        assertThat(isVideoGap(interval(3, 4.5), track(3, 20))).as("음성이 시작한 뒤").isFalse();
        assertThat(isVideoGap(beginning, track(0.5, 20))).as("0.5초 늦게 시작").isFalse();
        assertThat(isVideoGap(beginning, track(0.501, 20))).as("0.501초 늦게 시작").isTrue();
        assertThat(isVideoGap(interval(17, 18.5), track(0, 17.4))).as("음성이 먼저 끝남").isTrue();
        assertThat(isVideoGap(interval(10, 11.5), track(0, 17.4))).as("음성이 끝나기 전").isFalse();
        assertThat(isVideoGap(interval(10, 11.5), track(0, 20, interval(10.5, 11.1)))).as("도중에 끊김").isTrue();
    }

    @Test
    void aStillScreenWithoutAnyAudioTrackKeepsItsLimit() {
        assertThat(isVideoGap(interval(0, 2), TrackScan.EMPTY)).isFalse();
        assertThat(isVideoGap(interval(0, 2.001), TrackScan.EMPTY)).isTrue();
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

    /** 다음 파일이 연결과 동시에 시작해도 중간의 무송출은 판정의 근거로 남긴다(RC-D042 (4)). 끝난 뒤의 것은 남기지 않는다. */
    @Test
    void theEvidenceOfAReconnectionIsKept() {
        file(0, 100);
        file(250, 400);
        receiving("a", 0, 0, 90);
        absent(110, 240);
        receiving("b", 250, 260, 400);
        absent(410, 500);
        assertThat(judge().gaps()).filteredOn(gap -> gap.getTrack() == MediaTrack.VIDEO).singleElement()
                .satisfies(gap -> {
                    assertThat(gap.getKind()).isEqualTo(GapKind.NOT_PUBLISHING);
                    assertThat(gap.getEndedAt()).isEqualTo(at(250));
                });
        assertThat(hold()).isNull();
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

    /** 중지를 요청한 뒤의 빈 시간은 파일 안에서도 세지 않는다. 영상은 자르지 않는다(RC-D041 (5)). */
    @Test
    void aGapInsideTheFileIsCountedOnlyUpToThePolicyStop() {
        for (MediaTrack track : MediaTrack.values()) {
            TrackScan broken = track(0, 100, interval(90, 98));
            files.clear();
            file(0, 100, track == MediaTrack.VIDEO ? broken : track(0, 100),
                    track == MediaTrack.AUDIO ? broken : track(0, 100));
            stopRequestedAt = null;
            assertThat(hold()).isEqualTo(HoldReason.UNDETERMINED);
            stopRequestedAt = at(90);
            assertThat(judge().gaps()).isEmpty();
            stopRequestedAt = at(95);
            assertThat(hold()).as("정확히 5초").isNull();
            assertThat(judge().gaps()).singleElement().satisfies(gap -> {
                assertThat(gap.getStartedAt()).isEqualTo(at(90));
                assertThat(gap.getEndedAt()).isEqualTo(at(95));
            });
            assertThat(judge().merged()).isEqualTo(files);
            stopRequestedAt = at(95.001);
            assertThat(hold()).isEqualTo(HoldReason.UNDETERMINED);
        }
        files.clear();
        file(0, 100, track(0, 100), packets(100, interval(80, 80.1), interval(90, 90.1)));
        stopRequestedAt = at(85);
        assertThat(judge().shortAudioLossMs()).isEqualTo(100);
    }

    /**
     * 병합 대상은 모두 중지 전에 등록됐다. 그런데 중지 뒤에 시작한 파일이 있으면 두 시계가 어긋난 것이라, 중지 시각으로 공백을 빼지 않는다.
     */
    @Test
    void aStopThatContradictsTheFilesDoesNotExcuseGaps() {
        file(0, 50);
        file(50, 100, track(0, 50, interval(30, 38)), track(0, 50));
        stopRequestedAt = at(49.999);
        assertThat(hold()).isEqualTo(HoldReason.UNDETERMINED);
        stopRequestedAt = at(50);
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

    // 트랙 구성

    /** 경계를 강제로 정하면 미지원 코덱 연결이 쓴 파일이 섞일 수 있다(RC-D066 (3)). */
    @Test
    void videoThatIsNotH264IsNotPublished() {
        file(0, 100, new FileScan(Damage.NONE, List.of(AUDIO, new TrackFormat(MediaTrack.VIDEO, "hevc", "")),
                track(0, 100), track(0, 100)));
        assertThat(hold()).isEqualTo(HoldReason.UNSUPPORTED_TRACKS);
    }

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

    // 디코딩 손상(RC-T095)

    /** from초에 시작한 length초 파일. 손상은 파일의 시작부터 센 초다. */
    private void damaged(double from, double length, List<Interval> video, List<Interval> audio) {
        damaged(from, length, track(0, length), track(0, length), video, audio);
    }

    private void damaged(double from, double length, TrackScan video, TrackScan audio, List<Interval> videoDamage,
                         List<Interval> audioDamage) {
        file(from, from + length, new FileScan(Damage.NONE, List.of(AUDIO, VIDEO), video, audio, videoDamage,
                audioDamage));
    }

    private List<RecordingGap> gapsOf(MediaTrack track) {
        return judge().gaps().stream().filter(gap -> gap.getTrack() == track).toList();
    }

    @Test
    void fiveSecondsOfDamagePassAndMoreIsLost() {
        damaged(0, 100, List.of(interval(40, 45)), List.of());
        assertThat(hold()).isNull();
        assertThat(judge().gaps()).singleElement().satisfies(gap -> {
            assertThat(gap.getTrack()).isEqualTo(MediaTrack.VIDEO);
            assertThat(gap.getKind()).isEqualTo(GapKind.PUBLISHING);
            assertThat(gap.getStartedAt()).isEqualTo(at(40));
            assertThat(gap.getEndedAt()).isEqualTo(at(45));
        });
        files.clear();
        damaged(0, 100, List.of(interval(40, 45.001)), List.of());
        assertThat(hold()).isEqualTo(HoldReason.LOST);
    }

    @Test
    void damageAtTheStartOrTheEndIsJudgedTheSame() {
        for (double from : new double[]{0, 95}) {
            files.clear();
            damaged(0, 100, List.of(interval(from, from + 5)), List.of());
            assertThat(hold()).as("%s초부터", from).isNull();
            assertThat(gapsOf(MediaTrack.VIDEO)).singleElement().matches(gap -> gap.getStartedAt().equals(at(from)));
        }
        files.clear();
        damaged(0, 100, List.of(interval(94.999, 100)), List.of());
        assertThat(hold()).isEqualTo(HoldReason.LOST);
    }

    /** 영상의 짧은 간격은 세지 않지만 짧은 손상은 모두 센다(RC-D089 (4)). */
    @Test
    void everyShortDamageAddsUpToThirtySeconds() {
        List<Interval> damage = new ArrayList<>();
        for (int i = 0; i < 300; i++) {
            damage.add(interval(i, i + 0.1));
        }
        damaged(0, 400, damage, List.of());
        assertThat(hold()).as("0.1초 300번").isNull();
        assertThat(gapsOf(MediaTrack.VIDEO)).hasSize(300);
        damage.add(interval(300, 300.001));
        assertThat(hold()).isEqualTo(HoldReason.LOST);
        damage.clear();
        for (int i = 0; i < 301; i++) {
            damage.add(interval(i, i + 0.1));
        }
        files.clear();
        damaged(0, 400, List.of(), damage);
        assertThat(hold()).as("음성도 같다").isEqualTo(HoldReason.LOST);
    }

    /** 빈 시간은 모름이고 손상은 확인된 것이다. 이어지면 한 번의 공백이다. */
    @Test
    void damageNextToAGapIsOneGap() {
        TrackScan video = track(0, 100, interval(40, 43));
        damaged(0, 100, video, track(0, 100), List.of(interval(43, 45)), List.of());
        assertThat(hold()).as("3초와 2초").isNull();
        assertThat(gapsOf(MediaTrack.VIDEO)).extracting(RecordingGap::getKind)
                .containsExactly(GapKind.UNKNOWN, GapKind.PUBLISHING);
        files.clear();
        damaged(0, 100, video, track(0, 100), List.of(interval(43, 45.001)), List.of());
        assertThat(hold()).as("모름을 더해야 넘는다").isEqualTo(HoldReason.UNDETERMINED);
        files.clear();
        damaged(0, 100, video, track(0, 100), List.of(interval(39, 43.5)), List.of());
        assertThat(hold()).as("겹친 3초는 한 번만 센다").isNull();
    }

    /** 손상에 닿은 간격은 정지 화면으로 보지 않는다(RC-D047 (2)). */
    @Test
    void anIntervalThatTouchesDamageIsNotAStillScreen() {
        damaged(0, 100, track(0, 100, interval(40, 41.5)), track(0, 100), List.of(interval(41.5, 45.1)), List.of());
        assertThat(hold()).as("1.5초와 3.6초").isEqualTo(HoldReason.UNDETERMINED);
    }

    @Test
    void videoAndAudioDamageAreJudgedSeparately() {
        damaged(0, 100, List.of(interval(40, 45)), List.of(interval(45, 50)));
        assertThat(hold()).isNull();
        assertThat(gapsOf(MediaTrack.AUDIO)).singleElement().matches(gap -> gap.getKind() == GapKind.PUBLISHING);
    }

    @Test
    void aFileWhoseVideoIsAllDamagedIsLeftOutWithItsAudio() {
        file(0, 100);
        damaged(100, 5, List.of(interval(0, 5)), List.of());
        file(105, 200);
        assertThat(hold()).isNull();
        assertThat(judge().merged()).extracting(ScannedFile::segmentId).containsExactly(1L, 3L);
        for (MediaTrack track : MediaTrack.values()) {
            assertThat(gapsOf(track)).singleElement().satisfies(gap -> {
                assertThat(gap.getKind()).isEqualTo(GapKind.PUBLISHING);
                assertThat(gap.getStartedAt()).isEqualTo(at(100));
                assertThat(gap.getEndedAt()).isEqualTo(at(105));
            });
        }
        files.remove(2);
        files.remove(1);
        damaged(100, 5, track(0, 4.9), track(0, 5.001), List.of(interval(0, 4.9)), List.of());
        file(105.001, 200);
        assertThat(hold()).as("함께 빠진 음성이 5초를 넘는다").isEqualTo(HoldReason.LOST);
    }

    /** 영상 끝까지 깨진 뒤 음성만 조금 더 이어진 시간도 볼 영상이 없다. 이어진 공백이다(RC-D089 (5)). */
    @Test
    void theRestOfAFileThatEndsDamagedIsPartOfTheGap() {
        damaged(0, 10.4, track(0, 10), track(0, 10.4), List.of(interval(7, 10)), List.of());
        file(12.9, 100);
        assertThat(gapsOf(MediaTrack.VIDEO).stream().mapToLong(gap -> Duration.between(gap.getStartedAt(),
                gap.getEndedAt()).toMillis()).sum()).isEqualTo(5_900);
        assertThat(hold()).isNotNull();

        files.clear();
        damaged(0, 100.4, track(0, 100), track(0, 100.4), List.of(interval(95, 100)), List.of());
        assertThat(hold()).isEqualTo(HoldReason.UNDETERMINED);
        files.clear();
        damaged(0, 100.4, track(0, 100), track(0, 100.4), List.of(), List.of());
        assertThat(hold()).as("손상이 없으면 지금처럼 세지 않는다").isNull();
    }

    /**
     * 음성 패킷이 드문드문 깨지면 3시간에 손상이 수만 개가 된다. 고치기 전의 방식은 이 입력에 90초 넘게 걸렸다. 느린 CI에서도 걸리지 않게 상한을
     * 넉넉히 둔다.
     */
    @Test
    @Timeout(value = 20, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void tensOfThousandsOfDamagedRangesAreJudgedInTime() {
        int count = 50_000;
        List<Interval> damage = new ArrayList<>();
        List<Interval> losses = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            damage.add(new Interval(i * 200_000L, i * 200_000L + 20_000));
            losses.add(new Interval(i * 200_000L + 100_000, i * 200_000L + 120_000));
        }
        double length = count * 0.2;
        damaged(0, length, track(0, length), new TrackScan(1, 0, micros(length), List.of(), losses, 0, 0), List.of(),
                damage);
        Judgement judgement = judge();
        assertThat(judgement.hold()).isEqualTo(HoldReason.LOST);
        assertThat(judgement.gaps()).hasSize(count);
        assertThat(judgement.shortAudioLossMs()).isEqualTo(count * 40L);
    }

    /** 허용 시간 안이라도 보여 줄 영상이 없다(RC-D089 (7)). */
    @Test
    void nothingIsPublishedWithoutAnyGoodVideo() {
        damaged(0, 3, List.of(interval(0, 3)), List.of());
        assertThat(hold()).isEqualTo(HoldReason.LOST);
        assertThat(judge().merged()).isEmpty();
    }

    /** 중지한 뒤의 손상은 세지 않는다. */
    @Test
    void damageAfterTheStopIsNotCounted() {
        stopRequestedAt = at(50);
        damaged(0, 100, List.of(interval(60, 70)), List.of());
        assertThat(hold()).isNull();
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
