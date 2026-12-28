package com.yhs.livestreaming.recording.app;

import java.util.HashMap;
import java.util.Map;
import java.util.function.LongSupplier;
import org.slf4j.Logger;

/** 10초마다 반복되는 실패 로그를 줄인다: 같은 종류는 1분에 최대 한 번. 종류에는 식별자를 넣지 않는다. 여러 스레드가 함께 써도 된다. */
final class RecordingFailureLog {

    private static final long INTERVAL_NANOS = 60_000_000_000L;

    private final Logger log;
    private final LongSupplier nanos;
    private final Map<String, Long> lastLogged = new HashMap<>();

    RecordingFailureLog(Logger log, LongSupplier nanos) {
        this.log = log;
        this.nanos = nanos;
    }

    synchronized void warn(String kind, long broadcastId) {
        long now = nanos.getAsLong();
        Long last = lastLogged.get(kind);
        if (last != null && now - last < INTERVAL_NANOS) {
            return;
        }
        lastLogged.put(kind, now);
        log.warn("{}: broadcastId={}", kind, broadcastId);
    }
}
