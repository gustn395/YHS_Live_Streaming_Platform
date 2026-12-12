package com.yhs.livestreaming.streaming.app;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Iterator;
import java.util.Map;
import java.util.OptionalInt;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 방송별 시청자 수 메모리 캐시(ST-D046). 단일 인스턴스 전제(G-D016)라 서버 메모리에만 둔다.
 *
 * <ul>
 *   <li>항목은 집계가 끝난 시각부터 성공 {@code cacheTtl}, 집계 불가 {@code failureTtl} 동안 쓴다. 집계 중인 항목은 만료되지 않는다.</li>
 *   <li>같은 방송의 동시 Miss는 먼저 항목을 등록한 요청 하나만 집계하고 나머지는 그 결과를 기다린다. 등록 잠금은 항목 등록·자리 확보에만
 *       쓰고 집계는 잠금 밖에서 하므로 다른 방송의 조회는 기다리지 않는다.</li>
 *   <li>집계가 예외로 끝나도 집계 불가로 완료하므로 기다리는 요청이 남지 않는다. 만료 시각을 정하지 못하면(시각 범위를 넘는 TTL 등)
 *       그 결과는 이번 집계를 기다린 요청(집계한 요청 포함)에만 주고 항목은 지워 다음 요청이 다시 집계한다.</li>
 *   <li>상한에 닿으면 만료 항목을 지우고, 그래도 자리가 없으면 집계가 끝난 항목 하나를 지운다. 집계 중인 항목은 지우지 않으며 자리를 만들 수
 *       없으면 집계하지 않고 집계 불가다. 정교한 LRU는 두지 않는다.</li>
 * </ul>
 */
@Component
@EnableConfigurationProperties(ViewerCountProperties.class)
class ViewerCountCache {

    private static final Logger log = LoggerFactory.getLogger(ViewerCountCache.class);

    private final Duration cacheTtl;
    private final Duration failureTtl;
    private final int maxEntries;
    private final Clock clock;
    private final Map<Long, Entry> entries = new ConcurrentHashMap<>();
    /** 항목 등록과 자리 확보만 직렬화한다. 이 잠금 안에서 집계하거나 기다리지 않는다. */
    private final Object admission = new Object();

    ViewerCountCache(ViewerCountProperties properties, Clock clock) {
        this.cacheTtl = properties.cacheTtl();
        this.failureTtl = properties.failureTtl();
        this.maxEntries = properties.maxEntries();
        this.clock = clock;
    }

    OptionalInt get(long broadcastId, Supplier<OptionalInt> counter) {
        Entry entry = entries.get(broadcastId);
        if (entry == null || entry.isExpired(clock.instant())) {
            Entry created = new Entry();
            synchronized (admission) {
                entry = entries.get(broadcastId);
                if (entry == null || entry.isExpired(clock.instant())) {
                    // 만료된 같은 방송 항목을 바꾸는 것은 개수가 늘지 않아 자리를 확보하지 않는다
                    if (entry == null && !makeRoom()) {
                        return OptionalInt.empty();
                    }
                    entries.put(broadcastId, created);
                    entry = created;
                }
            }
            if (entry == created) {
                count(broadcastId, created, counter);
            }
        }
        return entry.result.join();
    }

    /** 현재 항목 수(테스트용 관찰). */
    int size() {
        return entries.size();
    }

    private void count(long broadcastId, Entry entry, Supplier<OptionalInt> counter) {
        OptionalInt result = OptionalInt.empty();
        try {
            OptionalInt counted = counter.get();
            result = counted == null ? OptionalInt.empty() : counted;
        } catch (RuntimeException ex) {
            log.warn("시청자 수 집계 실패: cause={}", ex.getClass().getName());
        } finally {
            try {
                entry.expiresAt = clock.instant().plus(result.isPresent() ? cacheTtl : failureTtl);
            } catch (RuntimeException ex) {
                // 만료 시각이 없으면 이 항목은 집계 중으로 남아 만료·제거되지 않으므로 캐시에서 뺀다
                log.warn("시청자 수 캐시 만료 계산 실패: cause={}", ex.getClass().getName());
                synchronized (admission) {
                    entries.remove(broadcastId, entry);
                }
            } finally {
                entry.result.complete(result);
            }
        }
    }

    /** {@link #admission} 안에서만 부른다. */
    private boolean makeRoom() {
        if (entries.size() < maxEntries) {
            return true;
        }
        Instant now = clock.instant();
        entries.values().removeIf(entry -> entry.isExpired(now));
        if (entries.size() < maxEntries) {
            return true;
        }
        for (Iterator<Entry> it = entries.values().iterator(); it.hasNext(); ) {
            if (!it.next().isCounting()) {
                it.remove();
                return true;
            }
        }
        return false;
    }

    private static final class Entry {

        private final CompletableFuture<OptionalInt> result = new CompletableFuture<>();
        /** 집계가 끝나면 정해진다. null이면 집계 중이다. */
        private volatile Instant expiresAt;

        boolean isCounting() {
            return expiresAt == null;
        }

        boolean isExpired(Instant now) {
            Instant expiry = expiresAt;
            return expiry != null && !now.isBefore(expiry);
        }
    }
}
