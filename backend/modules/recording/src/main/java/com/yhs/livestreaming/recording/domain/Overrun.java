package com.yhs.livestreaming.recording.domain;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * 방송당 한도를 넘긴 양(RC-D044 (3)·(4)). 넘어도 자르거나 보류하지 않고 기록만 한다. 중지 요청 시각은 Backend 시계이고 나머지는 MediaMTX
 * 시계라 원인은 두 시계의 차이만큼 어긋날 수 있다.
 *
 * @param reachedAt 실제로 한도에 닿은 시각. 넘지 않았으면 null
 * @param estimated 크기로 먼저 닿아 파일 안의 위치를 비율로 어림했는지
 */
public record Overrun(Instant reachedAt, boolean estimated, long overMs, long overBytes, Cause cause) {

    private static final long ALLOWANCE = 30_000_000;

    public enum Cause {
        NONE,
        /** 검사 주기와 마감 지연으로 생기는 30초까지의 초과. */
        WITHIN_ALLOWANCE,
        /** 중지를 늦게 요청했다. */
        REQUEST_DELAYED,
        /** 요청한 뒤에 늦게 멈췄다. */
        STOP_DELAYED,
        /** 중지를 요청했거나 적용한 기록이 없다. */
        UNKNOWN
    }

    /** 중지를 요청하고 적용한 시각. 없으면 null이다. */
    public record Stop(Instant requestedAt, Instant appliedAt) {
    }

    public static Overrun of(List<ScannedFile> files, Duration maxDuration, long maxBytes, Stop stop) {
        long maxMicros = maxDuration.toNanos() / 1_000;
        long total = files.stream().mapToLong(file -> file.scan().endMicros()).sum();
        long totalBytes = files.stream().mapToLong(ScannedFile::sizeBytes).sum();
        boolean overTime = total > maxMicros;
        boolean overSize = totalBytes > maxBytes;
        long duration = 0;
        long bytes = 0;
        for (ScannedFile file : files) {
            long length = file.scan().endMicros();
            // 파일의 끝에서 정확히 닿았어도 뒤에 파일이 더 있으면 그 끝이 닿은 때다
            long byTime = overTime && duration + length >= maxMicros ? maxMicros - duration : Long.MAX_VALUE;
            long bySize = overSize && bytes + file.sizeBytes() >= maxBytes
                    ? Math.round((double) (maxBytes - bytes) / file.sizeBytes() * length) : Long.MAX_VALUE;
            long reached = Math.min(byTime, bySize);
            if (reached != Long.MAX_VALUE) {
                Instant reachedAt = file.startedAt().plus(reached, ChronoUnit.MICROS);
                long over = total - duration - reached;
                return new Overrun(reachedAt, bySize < byTime && bySize < length, over / 1_000,
                        Math.max(0, totalBytes - maxBytes), causeOf(files, duration + reached, over, stop));
            }
            duration += length;
            bytes += file.sizeBytes();
        }
        return new Overrun(null, false, 0, 0, Cause.NONE);
    }

    /** @param reached 한도에 닿을 때까지의 녹화 시간. 늦은 정도도 무송출을 뺀 녹화 시간으로 잰다 */
    private static Cause causeOf(List<ScannedFile> files, long reached, long over, Stop stop) {
        if (over <= ALLOWANCE) {
            return Cause.WITHIN_ALLOWANCE;
        }
        if (stop.requestedAt() == null) {
            return Cause.UNKNOWN;
        }
        long requested = files.stream().mapToLong(file -> Math.min(file.scan().endMicros(),
                Math.max(0, ChronoUnit.MICROS.between(file.startedAt(), stop.requestedAt())))).sum();
        if (requested - reached > ALLOWANCE) {
            return Cause.REQUEST_DELAYED;
        }
        return stop.appliedAt() == null ? Cause.UNKNOWN : Cause.STOP_DELAYED;
    }
}
