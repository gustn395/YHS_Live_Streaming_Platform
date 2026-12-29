package com.yhs.livestreaming.recording.domain;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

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
}
