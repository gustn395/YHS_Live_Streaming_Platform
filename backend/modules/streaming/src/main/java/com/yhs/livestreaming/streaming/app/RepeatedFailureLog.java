package com.yhs.livestreaming.streaming.app;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;

/**
 * 반복되는 장애 로그의 출력량 제한(ST-D039 (5)). 같은 작업·같은 원인의 실패는 처음 한 번, 그 뒤 1분에 최대 한 번만 남기고, 실패를 남긴
 * 작업이 다시 성공하면 복구를 한 번 남긴다. 원인에는 식별자를 넣지 않는다(종류가 늘면 제한되지 않는다). 여러 스레드가 함께 써도 된다.
 */
public final class RepeatedFailureLog {

    private static final Duration INTERVAL = Duration.ofMinutes(1);

    private final Logger log;
    private final Clock clock;
    private final Map<String, Instant> lastLogged = new HashMap<>();
    private final Set<String> failing = new HashSet<>();

    public RepeatedFailureLog(Logger log, Clock clock) {
        this.log = log;
        this.clock = clock;
    }

    public synchronized void failed(String task, String detail) {
        String kind = task + " 실패: " + detail;
        Instant now = Instant.now(clock);
        Instant last = lastLogged.get(kind);
        if (last != null && now.isBefore(last.plus(INTERVAL))) {
            return;
        }
        lastLogged.put(kind, now);
        failing.add(task);
        log.warn(kind);
    }

    public synchronized void recovered(String task) {
        if (failing.remove(task)) {
            log.info("{} 복구", task);
        }
    }
}
