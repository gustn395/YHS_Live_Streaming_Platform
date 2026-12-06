package com.yhs.livestreaming.broadcast.app;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 자동 종료·대사의 방송별 실패 기록(BC-D065). 메모리에만 두므로 재시작하면 초기화된다(단일 인스턴스, G-D016).
 *
 * <ul>
 *   <li>연속 실패마다 다음 시도까지 지수 백오프(5초에서 두 배씩, 최대 300초)를 둔다.</li>
 *   <li>같은 대상이 연속 8회 실패하면 포기하고 ERROR 로그를 남긴다. 포기한 대상은 재시작 전까지 제외한다.</li>
 *   <li>기록은 같은 처리 대상(자동 종료는 그 중단 주기의 마감, 대사는 조회 세션)에만 적용한다. 대상이 바뀌면 이전 기록은 쓰지 않는다.</li>
 * </ul>
 *
 * 작업마다 인스턴스를 따로 두고, 기록은 {@link ConcurrentHashMap}의 원자 연산으로 바꿔 여러 스레드에서 불러도 안전하다.
 */
final class MaintenanceFailureTracker<T> {

    static final Duration INITIAL_BACKOFF = Duration.ofSeconds(5);
    static final Duration MAX_BACKOFF = Duration.ofSeconds(300);
    static final int GIVE_UP_AFTER = 8;

    private static final Logger log = LoggerFactory.getLogger(MaintenanceFailureTracker.class);

    private final String task;
    private final Clock clock;
    private final ConcurrentHashMap<Long, Failure<T>> failures = new ConcurrentHashMap<>();

    MaintenanceFailureTracker(String task, Clock clock) {
        this.task = task;
        this.clock = clock;
    }

    /** 같은 대상이 백오프 중이거나 포기됐으면 참. 다른 대상(새 중단 주기·다른 세션)의 기록으로는 제외하지 않는다. */
    boolean isExcluded(long broadcastId, T target) {
        Failure<T> failure = failures.get(broadcastId);
        return failure != null && failure.target.equals(target) && failure.excludes(clock.instant());
    }

    /** 지금 제외할 대상(방송 ID → 처리 대상). 자동 종료가 주기 시작 때 한 번 읽어, 조회한 대상 가운데 건너뛸 것을 정한다. */
    Map<Long, T> excludedTargets() {
        Instant now = clock.instant();
        Map<Long, T> excluded = new HashMap<>();
        failures.forEach((id, failure) -> {
            if (failure.excludes(now)) {
                excluded.put(id, failure.target);
            }
        });
        return excluded;
    }

    Set<Long> trackedIds() {
        return Set.copyOf(failures.keySet());
    }

    /** 지금도 같은 대상인 기록만 남긴다. 사라진 방송·바뀐 대상(종료·삭제·새 중단 주기·다른 세션)의 기록은 포기했어도 지운다. */
    void retainOnly(Map<Long, ?> current) {
        failures.entrySet().removeIf(entry -> !Objects.equals(current.get(entry.getKey()), entry.getValue().target));
    }

    /** 실패를 기록하고, 이번 실패로 포기했으면 참을 돌려준다. 다른 대상의 기록이 있으면 1회째부터 다시 센다. */
    boolean recordFailure(long broadcastId, T target) {
        Instant now = clock.instant();
        Failure<T> updated = failures.compute(broadcastId, (id, previous) -> {
            int count = previous != null && previous.target.equals(target) ? previous.count + 1 : 1;
            return new Failure<>(target, count, count >= GIVE_UP_AFTER ? null : now.plus(backoff(count)));
        });
        if (updated.givenUp()) {
            log.error("방송 {} 재시도 포기: broadcastId={}, 연속 실패={}", task, broadcastId, updated.count);
            return true;
        }
        return false;
    }

    void clear(long broadcastId) {
        failures.remove(broadcastId);
    }

    private static Duration backoff(int count) {
        Duration delay = INITIAL_BACKOFF.multipliedBy(1L << Math.min(count - 1, 16));
        return delay.compareTo(MAX_BACKOFF) > 0 ? MAX_BACKOFF : delay;
    }

    /** nextAttemptAt이 null이면 포기한 기록이다. */
    private record Failure<T>(T target, int count, Instant nextAttemptAt) {

        boolean givenUp() {
            return nextAttemptAt == null;
        }

        boolean excludes(Instant now) {
            return givenUp() || now.isBefore(nextAttemptAt);
        }
    }
}
