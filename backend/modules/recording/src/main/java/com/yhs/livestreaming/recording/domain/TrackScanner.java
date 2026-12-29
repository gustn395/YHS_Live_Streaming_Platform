package com.yhs.livestreaming.recording.domain;

import com.yhs.livestreaming.recording.domain.TrackScan.Interval;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.TreeMap;

/**
 * 한 트랙의 패킷을 차례로 받아 {@link TrackScan}을 만든다. 패킷을 모아 두지 않는다(RC-D043 (4)). 남기는 것은 0.5초를 넘는 간격(3시간에
 * 2만여 개까지)과 개수를 제한한 짧은 음성 간격뿐이다.
 *
 * <p>영상의 간격은 도착한 순서가 아니라 표시 시각의 순서로 센다. 뒤늦게 온 프레임이 이미 적은 간격 안에 들어가면 그 간격을 나눈다. 음성에는
 * 재정렬이 없으므로 뒤로 간 시각으로 공백을 메우지 않는다.
 *
 * <p>녹화 파일의 패킷 길이는 다음 패킷까지의 간격이라 빠진 시간이 길이에 들어 있다. 그래서 가장 흔한 간격의 평균을 음성 패킷 하나의 길이로 본다.
 * 한계: 송출 도중 패킷 길이가 바뀌면 긴 쪽을 공백으로 센다.
 */
public class TrackScanner {

    public static final long SHORT = 500_000;
    /**
     * H.264가 허용하는 재정렬. 이보다 많은 뒤쪽 프레임보다 늦게 온 것은 재정렬이 아니라 시각이 어긋난 것이라 간격을 메우지 않는다.
     */
    private static final int MAX_REORDER = 16;
    /** 단위 변환의 반올림. */
    private static final int JITTER_MS = 2;
    /** 짧은 음성 공백의 후보를 이만큼만 모은다. 공백 하나는 3ms 이상이라 추린 뒤 절반이 남으면 보통 누적 한도 30초를 넘는다. */
    private static final int MAX_LOSSES = 40_000;

    private final MediaTrack track;
    private final TreeMap<Long, Long> steps = new TreeMap<>();
    /** 가장 늦은 표시 시각들. 가장 작은 것이 맨 앞이다. */
    private final PriorityQueue<Long> newest = new PriorityQueue<>();
    /** 0.5초 이하인 음성 간격의 분포. 색인은 밀리초다. 분류에만 쓰고, 길이는 마이크로초로 더한 stepSums로 잰다. */
    private final long[] stepCounts = new long[(int) (SHORT / 1_000) + 1];
    private final long[] stepSums = new long[stepCounts.length];
    /** 짧은 음성 간격. 패킷의 길이는 끝나야 알 수 있어 모두 후보로 모으고, 가득 차면 그때까지의 길이로 추린다. */
    private final List<Interval> candidates = new ArrayList<>();
    /** 추릴 때 쓴 가장 긴 패킷 길이. 끝에서 정한 길이가 이보다 짧으면 버린 것 가운데 공백이 있었을 수 있다. */
    private int assumedPacket;
    /** 이 시각부터는 후보를 모으지 않는다. */
    private long fullFrom = Long.MAX_VALUE;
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
        } else if (pts - latest > SHORT) {
            steps.put(latest, pts);
        } else if (track == MediaTrack.VIDEO && pts < latest) {
            split(pts);
        } else if (track == MediaTrack.AUDIO && pts > latest) {
            addShort(new Interval(latest, pts));
        }
        packets++;
        if (packets == 1 || pts >= latest) {
            latest = pts;
            latestDuration = Math.max(0, duration);
        }
        if (track == MediaTrack.VIDEO) {
            newest.add(pts);
            if (newest.size() > MAX_REORDER + 1) {
                newest.poll();
            }
        }
    }

    /** 늦게 온 표시 시각이 적어 둔 간격 안에 있으면 나눈다. */
    private void split(long pts) {
        Map.Entry<Long, Long> step = steps.floorEntry(pts);
        if (step == null || step.getValue() <= pts || newest.size() > MAX_REORDER && pts < newest.peek()) {
            return;
        }
        steps.remove(step.getKey());
        if (pts - step.getKey() > SHORT) {
            steps.put(step.getKey(), pts);
        }
        if (step.getValue() - pts > SHORT) {
            steps.put(pts, step.getValue());
        }
    }

    private void addShort(Interval step) {
        stepCounts[millis(step)]++;
        stepSums[millis(step)] += step.length();
        if (fullFrom != Long.MAX_VALUE) {
            return;
        }
        candidates.add(step);
        if (candidates.size() == MAX_LOSSES) {
            int packet = usualStep();
            assumedPacket = Math.max(assumedPacket, packet);
            candidates.removeIf(candidate -> millis(candidate) <= packet + JITTER_MS);
            if (candidates.size() >= MAX_LOSSES / 2) {
                fullFrom = step.end();
            }
        }
    }

    private static int millis(Interval step) {
        return (int) Math.round(step.length() / 1_000.0);
    }

    public TrackScan finish() {
        if (packets == 0) {
            return TrackScan.EMPTY;
        }
        List<Interval> gaps = new ArrayList<>();
        if (track == MediaTrack.VIDEO) {
            steps.forEach((start, end) -> gaps.add(new Interval(start, end)));
            return new TrackScan(packets, first, latest + (latestDuration <= SHORT ? latestDuration : 0), gaps,
                    List.of(), 0, 0);
        }
        int packet = usualStep();
        long length = lengthOf(packet);
        long unplaced = 0;
        for (int step = packet + JITTER_MS + 1; step < stepCounts.length; step++) {
            unplaced += stepSums[step] - stepCounts[step] * length;
        }
        List<Interval> losses = new ArrayList<>();
        for (Interval step : candidates) {
            if (millis(step) > packet + JITTER_MS) {
                losses.add(new Interval(step.start() + length, step.end()));
                unplaced -= step.length() - length;
            }
        }
        steps.forEach((start, end) -> {
            Interval gap = new Interval(start + length, end);
            (gap.length() > SHORT ? gaps : losses).add(gap);
        });
        losses.sort(Comparator.comparingLong(Interval::start));
        long last = length == 0 ? Math.min(latestDuration, SHORT) : latestDuration == 0 ? length
                : Math.min(latestDuration, length + JITTER_MS * 1_000L);
        return new TrackScan(packets, first, latest + last, gaps, losses, unplaced,
                packet < assumedPacket || fullFrom == Long.MAX_VALUE ? first : fullFrom);
    }

    /** 평소 간격의 평균. 시각이 밀리초로 반올림돼 있으면 같은 길이가 이웃한 두 칸에 나뉘므로 양옆 1ms까지 넣는다. */
    private long lengthOf(int packet) {
        long count = 0;
        long sum = 0;
        for (int step = Math.max(1, packet - 1); packet > 0 && step <= Math.min(packet + 1, stepCounts.length - 1); step++) {
            count += stepCounts[step];
            sum += stepSums[step];
        }
        return count == 0 ? 0 : Math.round((double) sum / count);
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
