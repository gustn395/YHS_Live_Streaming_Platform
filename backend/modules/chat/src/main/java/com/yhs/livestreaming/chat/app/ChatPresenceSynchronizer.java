package com.yhs.livestreaming.chat.app;

import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 로컬 접속 상태를 저장소에 반영하는 전용 작업 스레드(CH-D046). 신호를 주는 쪽은 저장소와 DB를 기다리지 않는다.
 *
 * <ul>
 *   <li>신호는 쌓지 않는다. 바뀐 방송 ID 집합과 전체 갱신 표시만 남기고, 예약된 작업은 최대 하나다.</li>
 *   <li>작업은 예약 표시를 <b>먼저</b> 내리고 신호를 가져간 뒤 현재 상태를 읽는다. 그래서 쓰는 중에 온 변경은 다음 작업을 예약하고, 그
 *       사이 저장소에 남은 옛 값은 다음 작업이 고친다.</li>
 *   <li>한가할 때의 첫 변경은 바로 쓰고, 이어지는 변경은 1초(갱신 주기가 더 짧으면 그 주기) 간격으로 합친다. 이 간격은 정상
 *       상황의 목표이고 최대 반영 지연을 보장하지 않는다.</li>
 *   <li>저장소 쓰기가 실패하면 그 회차를 멈추고 남은 방송을 버린다. 다음 전체 갱신이 추적 중인 방송을 모두 다시 쓴다(CH-D048).</li>
 * </ul>
 */
@Component
public class ChatPresenceSynchronizer {

    private static final Duration MAX_MERGE_INTERVAL = Duration.ofSeconds(1);

    private static final Logger log = LoggerFactory.getLogger(ChatPresenceSynchronizer.class);

    private final ChatPresenceTracker tracker;
    private final ChatPresenceStore store;
    private final BroadcastQueryApi broadcasts;
    private final ScheduledExecutorService executor;
    private final long mergeNanos;

    private final Set<Long> changed = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean refreshRequested = new AtomicBoolean();
    private final AtomicBoolean scheduled = new AtomicBoolean();
    private volatile long lastRunNanos;
    /** 저장소 장애 중인지. 작업 스레드만 쓴다. */
    private boolean storeFailing;

    @Autowired
    ChatPresenceSynchronizer(ChatPresenceTracker tracker, ChatPresenceStore store, BroadcastQueryApi broadcasts,
                             ChatPresenceProperties properties) {
        this(tracker, store, broadcasts, new ScheduledThreadPoolExecutor(1, task -> {
            Thread thread = new Thread(task, "chat-presence");
            thread.setDaemon(true);
            return thread;
        }), mergeInterval(properties.refreshInterval()));
    }

    ChatPresenceSynchronizer(ChatPresenceTracker tracker, ChatPresenceStore store, BroadcastQueryApi broadcasts,
                             ScheduledExecutorService executor, Duration mergeInterval) {
        this.tracker = tracker;
        this.store = store;
        this.broadcasts = broadcasts;
        this.executor = executor;
        this.mergeNanos = mergeInterval.toNanos();
        this.lastRunNanos = System.nanoTime() - mergeNanos;
    }

    /** 로컬 상태를 바꾼 <b>뒤에</b> 부른다. */
    void markChanged(long broadcastId) {
        changed.add(broadcastId);
        schedule();
    }

    /** 추적 중인 모든 방송의 존재 확인과 기록 갱신을 요청한다. */
    void requestRefresh() {
        refreshRequested.set(true);
        schedule();
    }

    @PreDestroy
    void stop() {
        executor.shutdownNow();
    }

    /** 병합 때문에 갱신이 설정한 주기보다 늦게 돌지 않게 한다. 아주 짧은 설정에서 만료 전 갱신까지 보장하지는 않는다. */
    static Duration mergeInterval(Duration refreshInterval) {
        return refreshInterval.compareTo(MAX_MERGE_INTERVAL) < 0 ? refreshInterval : MAX_MERGE_INTERVAL;
    }

    private void schedule() {
        if (!scheduled.compareAndSet(false, true)) {
            return;
        }
        long delay = Math.max(0, mergeNanos - (System.nanoTime() - lastRunNanos));
        try {
            executor.schedule(this::run, delay, TimeUnit.NANOSECONDS);
        } catch (RejectedExecutionException stopped) {
            log.debug("chat presence synchronizer is stopped");
        }
    }

    private void run() {
        scheduled.set(false); // 신호를 가져가기 전에 내려야 그 뒤의 신호가 다음 작업을 예약한다
        lastRunNanos = System.nanoTime();
        Set<Long> targets = new HashSet<>();
        if (refreshRequested.getAndSet(false)) {
            targets.addAll(tracker.broadcasts());
            stopTrackingMissing(targets);
        }
        for (Long broadcastId : changed) {
            changed.remove(broadcastId); // 상태를 읽기 전에 지워야 그 뒤의 변경이 다시 남는다
            targets.add(broadcastId);
        }
        write(targets);
    }

    /**
     * 삭제 이벤트를 놓친 방송을 추적에서 뺀다(CH-D047 (4)). 기록을 쓰기 전에 확인하므로 삭제된 방송의 만료를 늘리지 않는다. 확인하지 못하면
     * 삭제로 보지 않고, DB가 느릴 때 방송마다 기다리지 않도록 이번 회차의 나머지 확인도 건너뛴다.
     */
    private void stopTrackingMissing(Set<Long> broadcastIds) {
        for (Long broadcastId : broadcastIds) {
            try {
                if (broadcasts.findStatus(broadcastId).isEmpty()) {
                    tracker.stopTracking(broadcastId);
                }
            } catch (RuntimeException failure) {
                log.warn("chat presence broadcast check failed, keeping records: error={}",
                        failure.getClass().getSimpleName());
                return;
            }
        }
    }

    private void write(Set<Long> broadcastIds) {
        for (Long broadcastId : broadcastIds) {
            try {
                store.replace(broadcastId, tracker.connections(broadcastId));
            } catch (RuntimeException failure) {
                if (!storeFailing) { // 장애가 이어지는 동안 반복해서 남기지 않는다
                    log.warn("chat presence write failed, retrying at next signal: error={}",
                            failure instanceof ChatPresenceUnavailableException unavailable ? unavailable.failureType()
                                    : failure.getClass().getName());
                }
                storeFailing = true;
                return;
            }
            if (storeFailing) {
                storeFailing = false;
                log.info("chat presence write recovered");
            }
        }
    }
}
