package com.yhs.livestreaming.recording.domain;

import com.yhs.livestreaming.recording.domain.TrackScan.Interval;
import java.util.ArrayList;
import java.util.List;

/**
 * 한 트랙의 패킷을 차례로 받아 {@link TrackScan}을 만든다. 패킷을 모아 두지 않는다(RC-D043 (4)). 남기는 것은 0.5초를 넘는 간격뿐이라
 * 3시간이어도 2만여 개를 넘지 않는다.
 *
 * <p>녹화 파일의 패킷 길이는 다음 패킷까지의 간격이라 빠진 시간이 길이에 들어 있다. 그래서 가장 흔한 간격을 음성 패킷 하나의 길이로 본다.
 * 한계: 송출 도중 패킷 길이가 바뀌면 긴 쪽을 공백으로 센다.
 */
public class TrackScanner {

    public static final long SHORT = 500_000;
    /** 단위 변환의 반올림. */
    private static final int JITTER_MS = 2;

    private final MediaTrack track;
    private final List<Interval> steps = new ArrayList<>();
    /** 0.5초 이하인 음성 간격의 분포. 색인은 밀리초다. */
    private final long[] stepCounts = new long[(int) (SHORT / 1_000) + 1];
    private long packets;
    private long first;
    private long latest;
    private long latestDuration;

    public TrackScanner(MediaTrack track) {
        this.track = track;
    }

    /** @param duration 모르면 0 */
    public void add(long pts, long duration, boolean key) {
        if (packets == 0) {
            if (track == MediaTrack.VIDEO && !key) {
                return;
            }
            first = pts;
        } else {
            long step = pts - latest;
            if (step > SHORT) {
                steps.add(new Interval(latest, pts));
            } else if (step >= 0) {
                stepCounts[(int) Math.round(step / 1_000.0)]++;
            }
        }
        packets++;
        if (packets == 1 || pts >= latest) {
            latest = pts;
            latestDuration = Math.max(0, duration);
        }
    }

    public TrackScan finish() {
        if (packets == 0) {
            return TrackScan.EMPTY;
        }
        if (track == MediaTrack.VIDEO) {
            return new TrackScan(packets, first, latest + (latestDuration <= SHORT ? latestDuration : 0),
                    List.copyOf(steps), 0);
        }
        int packet = usualStep();
        long length = packet * 1_000L;
        long shortLoss = 0;
        for (int step = packet + JITTER_MS + 1; step < stepCounts.length; step++) {
            shortLoss += stepCounts[step] * (step - packet) * 1_000L;
        }
        List<Interval> gaps = new ArrayList<>();
        for (Interval step : steps) {
            Interval gap = new Interval(step.start() + length, step.end());
            if (gap.end() - gap.start() > SHORT) {
                gaps.add(gap);
            } else {
                shortLoss += gap.end() - gap.start();
            }
        }
        long last = length == 0 ? Math.min(latestDuration, SHORT) : latestDuration == 0 ? length
                : Math.min(latestDuration, length + JITTER_MS * 1_000L);
        return new TrackScan(packets, first, latest + last, List.copyOf(gaps), shortLoss);
    }

    private int usualStep() {
        int usual = 0;
        for (int step = 1; step < stepCounts.length; step++) {
            if (stepCounts[step] > stepCounts[usual] || usual == 0) {
                usual = step;
            }
        }
        return stepCounts[usual] == 0 ? 0 : usual;
    }
}
