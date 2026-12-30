package com.yhs.livestreaming.recording.domain;

import com.yhs.livestreaming.recording.domain.RecordingGap.GapKind;
import com.yhs.livestreaming.recording.domain.TrackScan.Interval;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 공개한 뒤 늦게 온 파일로 확인한 유실(RC-D062). 늦은 파일에 데이터가 있으면 그 시간에 송출이 있었다는 증거다. 그 시간이 공개한 영상에 없을
 * 때만 유실로 세고, 모름은 세지 않는다. 외부를 부르지 않는다.
 *
 * @param found   새로 확인한 유실 구간. 이미 유실로 기록한 시간은 뺀다
 * @param exceeds 이미 기록한 유실과 합쳐 기준(RC-D041 (1))을 넘었는지
 */
public record LateLoss(List<RecordingGap> found, boolean exceeds) {

    /**
     * @param timeline 공개한 결과의 타임라인
     * @param gaps     공개한 결과에 기록된 공백
     */
    public static LateLoss of(long recordingId, List<TimelineEntry> timeline, List<RecordingGap> gaps,
                              ScannedFile late) {
        List<Interval> merged = timeline.stream().map(entry -> {
            long start = micros(entry.getStartedAt());
            return new Interval(start, start + (entry.getVideoEndMs() - entry.getVideoStartMs()) * 1_000);
        }).toList();
        if (merged.stream().anyMatch(entry -> Math.min(entry.end(), late.end())
                - Math.max(entry.start(), late.start()) > RecordingJudge.MAX_OVERLAP)) {
            return new LateLoss(List.of(), false);
        }
        List<RecordingGap> found = new ArrayList<>();
        boolean exceeds = false;
        for (MediaTrack track : MediaTrack.values()) {
            List<Interval> known = gaps.stream().filter(gap -> gap.getTrack() == track
                    && gap.getKind() == GapKind.PUBLISHING).map(LateLoss::rangeOf).toList();
            List<Interval> anyGap = gaps.stream().filter(gap -> gap.getTrack() == track).map(LateLoss::rangeOf)
                    .toList();
            List<Interval> added = new ArrayList<>(subtract(subtract(receivedBy(late, track),
                    subtract(merged, anyGap)), known));
            added.removeIf(range -> range.length() <= TrackScanner.SHORT);
            added.forEach(range -> found.add(new RecordingGap(recordingId, track, GapKind.PUBLISHING,
                    instant(range.start()), instant(range.end()))));
            List<Interval> lost = new ArrayList<>(known);
            lost.addAll(added);
            exceeds |= !added.isEmpty() && exceedsLimit(union(lost));
        }
        return new LateLoss(List.copyOf(found), exceeds);
    }

    private static boolean exceedsLimit(List<Interval> lost) {
        return lost.stream().anyMatch(range -> range.length() > RecordingJudge.MAX_GAP)
                || lost.stream().mapToLong(Interval::length).sum() > RecordingJudge.MAX_TOTAL;
    }

    private static List<Interval> receivedBy(ScannedFile late, MediaTrack track) {
        TrackScan scan = track == MediaTrack.VIDEO ? late.scan().video() : late.scan().audio();
        if (scan.isEmpty()) {
            return List.of();
        }
        List<Interval> holes = scan.intervals().stream()
                .filter(hole -> track == MediaTrack.AUDIO || hole.length() > RecordingJudge.STILL_SCREEN).toList();
        return subtract(List.of(new Interval(scan.firstMicros(), Math.max(scan.firstMicros(), scan.endMicros()))), holes)
                .stream().map(range -> new Interval(late.start() + range.start(), late.start() + range.end())).toList();
    }

    private static List<Interval> union(List<Interval> ranges) {
        List<Interval> result = new ArrayList<>();
        for (Interval range : ranges.stream().sorted(Comparator.comparingLong(Interval::start)).toList()) {
            Interval last = result.isEmpty() ? null : result.get(result.size() - 1);
            if (last != null && range.start() <= last.end()) {
                result.set(result.size() - 1, new Interval(last.start(), Math.max(last.end(), range.end())));
            } else {
                result.add(range);
            }
        }
        return result;
    }

    private static List<Interval> subtract(List<Interval> ranges, List<Interval> removed) {
        List<Interval> result = new ArrayList<>();
        List<Interval> holes = union(removed);
        for (Interval range : ranges) {
            long at = range.start();
            for (Interval hole : holes) {
                if (hole.end() <= at || hole.start() >= range.end()) {
                    continue;
                }
                if (hole.start() > at) {
                    result.add(new Interval(at, hole.start()));
                }
                at = Math.min(range.end(), hole.end());
            }
            if (at < range.end()) {
                result.add(new Interval(at, range.end()));
            }
        }
        return result;
    }

    private static Interval rangeOf(RecordingGap gap) {
        return new Interval(micros(gap.getStartedAt()), micros(gap.getEndedAt()));
    }

    private static long micros(Instant instant) {
        return ChronoUnit.MICROS.between(Instant.EPOCH, instant);
    }

    private static Instant instant(long micros) {
        return Instant.EPOCH.plus(Duration.of(micros, ChronoUnit.MICROS));
    }
}
