package com.yhs.livestreaming.recording.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.recording.domain.TrackScan.Interval;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

class TrackScannerTest {

    private static final long MS = 1_000;

    @Test
    void videoStartsAtTheFirstKeyFrameAndKeepsIntervalsOverHalfASecond() {
        TrackScanner video = new TrackScanner(MediaTrack.VIDEO);
        video.add(0, 33 * MS, false);
        video.add(1_000 * MS, 500 * MS, true);
        video.add(1_500 * MS, 501 * MS, false);
        video.add(2_001 * MS, 33 * MS, false);

        TrackScan scan = video.finish();
        assertThat(scan.firstMicros()).isEqualTo(1_000 * MS);
        assertThat(scan.endMicros()).isEqualTo(2_034 * MS);
        assertThat(scan.intervals()).containsExactly(new Interval(1_500 * MS, 2_001 * MS));
        assertThat(scan.isEmpty()).isFalse();
    }

    @Test
    void videoWithoutAKeyFrameIsEmpty() {
        TrackScanner video = new TrackScanner(MediaTrack.VIDEO);
        video.add(0, 33 * MS, false);
        assertThat(video.finish().isEmpty()).isTrue();
    }

    /** B 프레임이 있으면 표시 시각이 뒤로 간다. */
    @Test
    void reorderedVideoIsNotAnInterval() {
        TrackScanner video = new TrackScanner(MediaTrack.VIDEO);
        video.add(0, 33 * MS, true);
        video.add(400 * MS, 33 * MS, false);
        video.add(200 * MS, 33 * MS, false);
        video.add(800 * MS, 33 * MS, false);
        TrackScan scan = video.finish();
        assertThat(scan.intervals()).isEmpty();
        assertThat(scan.endMicros()).isEqualTo(833 * MS);
    }

    private static TrackScan video(List<Long> frames) {
        TrackScanner scanner = new TrackScanner(MediaTrack.VIDEO);
        for (int i = 0; i < frames.size(); i++) {
            scanner.add(frames.get(i) * MS, 33 * MS, i == 0);
        }
        return scanner.finish();
    }

    /** 공백은 도착한 순서가 아니라 표시 시각의 순서로 센다. */
    @Test
    void theOrderOfArrivalDoesNotChangeTheIntervals() {
        assertThat(video(List.of(0L, 1_200L, 400L, 800L)).intervals()).isEmpty();
        assertThat(video(List.of(0L, 1_800L, 600L, 1_201L)).intervals())
                .isEqualTo(video(List.of(0L, 600L, 1_201L, 1_800L)).intervals()).hasSize(3);

        Random random = new Random(285);
        for (int round = 0; round < 200; round++) {
            List<Long> frames = new ArrayList<>(List.of(0L));
            for (int i = 0; i < 160; i++) {
                frames.add(frames.get(i) + (random.nextInt(4) == 0 ? 300 + random.nextInt(900) : 33));
            }
            List<Long> arrived = new ArrayList<>(frames);
            for (int from = 1; from < arrived.size(); from += 16) {
                Collections.shuffle(arrived.subList(from, Math.min(arrived.size(), from + 16)), random);
            }
            assertThat(video(arrived)).isEqualTo(video(frames));
        }
    }

    /** H.264가 허용하는 재정렬은 16장까지다. 그보다 늦은 시각은 재정렬이 아니라 시각이 어긋난 것이라 공백을 메우지 않는다. */
    @Test
    void aFrameLaterThanAnyReorderingDoesNotFillAnInterval() {
        for (int later : new int[]{16, 17}) {
            List<Long> frames = new ArrayList<>(List.of(0L));
            for (int i = 0; i < later; i++) {
                frames.add(700L + i * 33);
            }
            frames.add(350L);
            assertThat(video(frames).intervals()).as("먼저 온 뒤쪽 프레임 %d장", later).hasSize(later == 16 ? 0 : 1);
        }
    }

    /** 첫 키프레임보다 먼저 표시할 프레임은 재생되지 않으므로 시작을 앞당기지 않는다. */
    @Test
    void framesBeforeTheFirstKeyFrameAreIgnored() {
        TrackScan scan = video(List.of(1_000L, 200L, 1_033L));
        assertThat(scan.firstMicros()).isEqualTo(1_000 * MS);
        assertThat(scan.intervals()).isEmpty();
    }

    /** 파일의 음성 길이에는 빠진 시간이 들어 있다. 가장 흔한 간격의 평균을 패킷 하나의 길이로 본다. */
    @Test
    void audioLossIsTheTimeBeyondOnePacket() {
        TrackScanner audio = new TrackScanner(MediaTrack.AUDIO);
        long at = 0;
        for (int i = 0; i < 50; i++) {
            long step = i == 10 ? 60 : i == 20 ? 520 : i == 30 ? 521 : 20;
            audio.add(at * MS, step * MS, true);
            at += step;
        }
        TrackScan scan = audio.finish();
        assertThat(scan.shortLosses()).as("0.5초 이하의 공백 40ms + 500ms").containsExactly(
                new Interval(220 * MS, 260 * MS), new Interval(460 * MS, 960 * MS));
        assertThat(scan.unplacedMicros()).isZero();
        assertThat(scan.intervals()).singleElement()
                .satisfies(gap -> assertThat(gap.end() - gap.start()).isEqualTo(501 * MS));
        assertThat(scan.endMicros()).isEqualTo(at * MS);
    }

    @Test
    void steadyAudioHasNoLossDespiteRounding() {
        TrackScanner audio = new TrackScanner(MediaTrack.AUDIO);
        for (int i = 0; i < 1_000; i++) {
            audio.add(i * 21_333L + i / 3, 21_333, true);
        }
        assertThat(audio.finish().shortLosses()).isEmpty();
    }

    /** 공백이 아무리 많아도 위치는 정해진 수만 두고 나머지는 합계로 남긴다(RC-D043 (4)). */
    @Test
    void theNumberOfPlacedLossesIsBounded() {
        TrackScanner audio = new TrackScanner(MediaTrack.AUDIO);
        long at = 0;
        for (int i = 0; i < 180_000; i++) {
            audio.add(at * MS, 20 * MS, true);
            at += i % 3 == 0 ? 30 : 20;
        }
        TrackScan scan = audio.finish();
        long placed = scan.shortLosses().stream().mapToLong(loss -> loss.end() - loss.start()).sum();
        assertThat(scan.shortLosses()).hasSizeLessThanOrEqualTo(40_000);
        assertThat(placed).isGreaterThan(30_000 * MS);
        assertThat(placed + scan.unplacedMicros()).isEqualTo(600_000 * MS);
        assertThat(scan.unplacedFrom()).isGreaterThanOrEqualTo(scan.shortLosses().get(scan.shortLosses().size() - 1).end());
    }

    private static TrackScan audio(long... packets) {
        TrackScanner scanner = new TrackScanner(MediaTrack.AUDIO);
        for (long at : packets) {
            scanner.add(at * MS, 20 * MS, true);
        }
        return scanner.finish();
    }

    /** 평소 간격을 알기 전에 빠진 음성도 위치를 남긴다. */
    @Test
    void aLossRightAfterTheFirstPacketIsPlaced() {
        TrackScan scan = audio(0, 120, 140, 160, 180, 200);
        assertThat(scan.shortLosses()).containsExactly(new Interval(20 * MS, 120 * MS));
        assertThat(scan.unplacedMicros()).isZero();
    }

    /** 앞에서 가정한 패킷 길이가 나중에 틀린 것으로 드러나면, 버린 후보는 어디에든 있을 수 있다. */
    @Test
    void aWrongFirstGuessOfThePacketLengthIsNotPlacedLate() {
        TrackScanner audio = new TrackScanner(MediaTrack.AUDIO);
        long at = 0;
        for (int i = 0; i < 100_000; i++) {
            audio.add(at * MS, 20 * MS, true);
            at += i < 45_000 ? 60 : 20;
        }
        TrackScan scan = audio.finish();
        assertThat(scan.unplacedMicros()).isPositive();
        assertThat(scan.unplacedFrom()).isZero();
        assertThat(scan.unplacedMicros() + scan.shortLosses().stream().mapToLong(Interval::length).sum())
                .isEqualTo(45_000 * 40 * MS);
    }

    /** 패킷 길이가 밀리초로 떨어지지 않아도, 시각이 밀리초로 반올림돼 있어도 오차가 눈에 띄게 쌓이지 않는다. */
    @Test
    void repeatedLossesDoNotAccumulateRounding() {
        for (double packet : new double[]{20_000, 21_333.333, 22_500, 23_219.955, 60_000}) {
            for (int unit : new int[]{1, 1_000}) {
                TrackScanner audio = new TrackScanner(MediaTrack.AUDIO);
                int lost = 0;
                for (int i = 0; i < 100_000; i++) {
                    if (i % 50 == 25) {
                        lost++;
                    } else {
                        audio.add(Math.round(i * packet / unit) * unit, Math.round(packet), true);
                    }
                }
                TrackScan scan = audio.finish();
                long found = scan.unplacedMicros() + scan.shortLosses().stream().mapToLong(Interval::length).sum();
                assertThat(Math.abs(found - lost * packet)).as("패킷 %s, 시각 단위 %d", packet, unit)
                        .isLessThan(unit == 1 ? 1_000 : 10_000);
            }
        }
    }

    /** 음성에는 재정렬이 없다. 뒤로 간 시각은 어긋난 것이라 공백을 메우지 않는다. */
    @Test
    void audioThatGoesBackDoesNotFillAGap() {
        assertThat(audio(0, 20, 40, 940, 500, 960, 980).intervals()).containsExactly(new Interval(60 * MS, 940 * MS));
    }

    /** 드물게 짧은 패킷이 섞여도 평소 길이의 패킷은 공백이 아니다. */
    @Test
    void aRareShortPacketDoesNotTurnTheOthersIntoLosses() {
        TrackScanner audio = new TrackScanner(MediaTrack.AUDIO);
        long at = 0;
        for (int i = 0; i < 100_000; i++) {
            audio.add(at * MS, 20 * MS, true);
            at += i == 3 ? 10 : i == 90_000 ? 120 : 20;
        }
        TrackScan scan = audio.finish();
        assertThat(scan.shortLosses()).singleElement().satisfies(loss -> assertThat(loss.length()).isEqualTo(100 * MS));
        assertThat(scan.unplacedMicros()).isZero();
    }
}
