package com.yhs.livestreaming.recording.domain;

import com.yhs.livestreaming.recording.domain.TrackScan.Interval;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * 검사한 병합 대상 파일.
 *
 * @param startedAt 파일 이름의 시각
 */
public record ScannedFile(long segmentId, Instant startedAt, Instant modifiedAt, long sizeBytes, FileScan scan) {

    long start() {
        return ChronoUnit.MICROS.between(Instant.EPOCH, startedAt);
    }

    long end() {
        return start() + scan.endMicros();
    }

    /** 손상된 시간을 실제 시각으로. */
    List<Interval> damageOf(MediaTrack track) {
        return shift(scan.damageOf(track));
    }

    /** 파일의 시작부터 센 시간을 실제 시각으로 바꾼다. */
    List<Interval> shift(List<Interval> ranges) {
        return ranges.stream().map(range -> new Interval(start() + range.start(), start() + range.end())).toList();
    }
}
