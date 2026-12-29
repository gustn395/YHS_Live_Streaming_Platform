package com.yhs.livestreaming.recording.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.recording.domain.TrackScan.Interval;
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

    /** 파일의 음성 길이에는 빠진 시간이 들어 있다. 가장 흔한 간격을 패킷 하나의 길이로 본다. */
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
        assertThat(scan.shortLossMicros()).as("0.5초 이하의 공백 40ms + 500ms").isEqualTo(540 * MS);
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
        assertThat(audio.finish().shortLossMicros()).isZero();
    }
}
