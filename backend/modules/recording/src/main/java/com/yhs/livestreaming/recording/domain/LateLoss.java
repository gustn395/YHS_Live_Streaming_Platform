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
 * @param found   새로 남길 공백. 확인한 유실은 PUBLISHING, 늦은 파일 안의 0.5초 넘는 빈 시간은 UNKNOWN이다. 이미 기록한 시간은 뺀다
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
        long publishedEnd = merged.stream().mapToLong(Interval::end).max().orElse(Long.MIN_VALUE);
        List<RecordingGap> found = new ArrayList<>();
        boolean exceeds = false;
        for (MediaTrack track : MediaTrack.values()) {
            List<Interval> known = gaps.stream().filter(gap -> gap.getTrack() == track
                    && gap.getKind() == GapKind.PUBLISHING).map(LateLoss::rangeOf).toList();
            List<Interval> anyGap = gaps.stream().filter(gap -> gap.getTrack() == track).map(LateLoss::rangeOf)
                    .toList();
            List<Interval> published = subtract(merged, anyGap);
            List<Interval> damaged = late.damageOf(track);
            List<Interval> packets = packetsOf(late, track);
            // 손상 범위 안에서 패킷이 비어도 확인된 손상이다(RC-D089 (5))
            List<Interval> received = new ArrayList<>(packets);
            received.addAll(damaged);
            List<Interval> added = new ArrayList<>(subtract(subtract(union(received), published), known));
            if (track == MediaTrack.VIDEO) {
                // 음성의 짧은 공백은 누적에 더한다. 영상은 프레임 간격이 원래 변하므로 짧으면 손상만 더한다(RC-D041 (2)·(3), RC-D089 (4))
                List<Interval> brief = added.stream().filter(range -> range.length() <= TrackScanner.SHORT).toList();
                added.removeIf(range -> range.length() <= TrackScanner.SHORT);
                added.addAll(subtract(brief, subtract(brief, damaged)));
            }
            added.forEach(range -> found.add(gap(recordingId, track, GapKind.PUBLISHING, range)));
            if (!received.isEmpty()) {
                // 다음 늦은 파일이 이 빈 시간의 앞뒤를 한 유실로 볼 수 있게 남긴다. 세지는 않는다. 손상이 그 일부를 덮었으면 남은 것이 짧아도 남긴다
                List<Interval> empty = subtract(subtract(subtract(List.of(whole(late)), packets), published), anyGap)
                        .stream().filter(range -> range.length() > TrackScanner.SHORT).toList();
                subtract(empty, damaged).forEach(range -> found.add(gap(recordingId, track, GapKind.UNKNOWN, range)));
            }
            List<Interval> lost = new ArrayList<>(known);
            lost.addAll(added);
            List<Interval> apart = new ArrayList<>(published);
            List<Interval> connected = new ArrayList<>(List.of(whole(late)));
            gaps.stream().filter(gap -> gap.getTrack() == track).forEach(gap ->
                    (gap.getKind() == GapKind.NOT_PUBLISHING ? apart : connected).add(rangeOf(gap)));
            exceeds |= !added.isEmpty() && exceedsLimit(union(lost), apart, connected, publishedEnd);
        }
        return new LateLoss(List.copyOf(found), exceeds);
    }

    /**
     * 한 번의 유실은 공개한 영상에 없는 이어진 시간이고, 그 안에서 송출을 확인한 시간만 더한다. 더하는 방식은 {@link RecordingJudge}와 같다.
     *
     * @param apart        공개한 영상에 있거나 송출이 없던 시간. 이것을 사이에 둔 유실은 따로다
     * @param connected    같은 송출이 이어졌다고 볼 수 있는 시간. 떨어진 유실은 그 사이가 이 안에 있을 때 잇는다
     * @param publishedEnd 공개한 영상의 끝. 그 뒤에는 관찰 기록이 없어 0.5초까지는 파일이 바뀌며 생긴 틈으로 본다. 그 앞의 기록 없는 틈은
     *                     0.5초 이하라 남기지 않은 무송출일 수 있어 잇지 않는다
     */
    private static boolean exceedsLimit(List<Interval> lost, List<Interval> apart, List<Interval> connected,
                                        long publishedEnd) {
        long total = 0;
        long single = 0;
        Interval last = null;
        for (Interval range : lost) {
            Interval between = last == null ? null : new Interval(last.end(), range.start());
            boolean joined = between != null && apart.stream().noneMatch(between::overlaps)
                    && (between.start() >= publishedEnd && between.length() <= TrackScanner.SHORT
                    || subtract(List.of(between), connected).isEmpty());
            single = (joined ? single : 0) + range.length();
            total += range.length();
            if (single > RecordingJudge.MAX_GAP) {
                return true;
            }
            last = range;
        }
        return total > RecordingJudge.MAX_TOTAL;
    }

    private static List<Interval> packetsOf(ScannedFile late, MediaTrack track) {
        TrackScan scan = track == MediaTrack.VIDEO ? late.scan().video() : late.scan().audio();
        if (scan.isEmpty()) {
            return List.of();
        }
        List<Interval> holes = new ArrayList<>(scan.intervals());
        if (track == MediaTrack.AUDIO) {
            holes.addAll(scan.shortLosses());
        } else {
            holes.removeIf(hole -> hole.length() <= RecordingJudge.STILL_SCREEN && !late.scan().touchesVideoDamage(hole));
        }
        return late.shift(subtract(List.of(new Interval(scan.firstMicros(),
                Math.max(scan.firstMicros(), scan.endMicros()))), holes));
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

    static List<Interval> subtract(List<Interval> ranges, List<Interval> removed) {
        List<Interval> result = new ArrayList<>();
        List<Interval> holes = union(removed);
        for (Interval range : ranges) {
            long at = range.start();
            for (int i = firstEndingAfter(holes, at); i < holes.size() && holes.get(i).start() < range.end(); i++) {
                Interval hole = holes.get(i);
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

    /** @param sorted 순서대로이고 겹치지 않는다 */
    private static int firstEndingAfter(List<Interval> sorted, long at) {
        int low = 0;
        int high = sorted.size();
        while (low < high) {
            int middle = (low + high) >>> 1;
            if (sorted.get(middle).end() <= at) {
                low = middle + 1;
            } else {
                high = middle;
            }
        }
        return low;
    }

    private static Interval whole(ScannedFile file) {
        return new Interval(file.start(), file.end());
    }

    private static RecordingGap gap(long recordingId, MediaTrack track, GapKind kind, Interval range) {
        return new RecordingGap(recordingId, track, kind, instant(range.start()), instant(range.end()));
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
