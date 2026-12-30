package com.yhs.livestreaming.recording.app;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.LongSupplier;

/** 마감하지 않은 파일이 30초 동안 그대로였는지 본다(RC-D033 (1)). 이미 끝난 방송의 파일에만 쓴다. 물리 정리와 대사가 하나씩 두고 한 스레드에서만
 * 부른다. */
class QuietFiles {

    private static final long STABLE = Duration.ofSeconds(30).toNanos();

    private record Look(long sizeBytes, Instant modifiedAt, long sinceNanos) {
    }

    private final LongSupplier nanos;
    private final Map<String, Look> looks = new HashMap<>();
    private final Set<String> asked = new HashSet<>();

    QuietFiles(LongSupplier nanos) {
        this.nanos = nanos;
    }

    /** 새 회차. 지난 회차에 묻지 않은 파일은 잊고 처음부터 다시 센다. */
    void nextRound() {
        looks.keySet().retainAll(asked);
        asked.clear();
    }

    boolean isQuiet(ObservedFile file) {
        asked.add(file.file().relativePath());
        long now = nanos.getAsLong();
        Look look = looks.compute(file.file().relativePath(), (path, last) -> last != null
                && last.sizeBytes() == file.sizeBytes() && last.modifiedAt().equals(file.modifiedAt()) ? last
                : new Look(file.sizeBytes(), file.modifiedAt(), now));
        return now - look.sinceNanos() >= STABLE;
    }
}
