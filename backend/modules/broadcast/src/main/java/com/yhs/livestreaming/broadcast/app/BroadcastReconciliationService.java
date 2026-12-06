package com.yhs.livestreaming.broadcast.app;

import com.yhs.livestreaming.broadcast.app.api.ActiveStreamLookup;
import com.yhs.livestreaming.broadcast.app.api.ActiveStreamStatus;
import com.yhs.livestreaming.broadcast.app.api.BroadcastTransitionResult;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * 기동 뒤 1회 LIVE 대사(BC-D063·BC-D064). 포트 구현체가 없으면 WARN 로그를 남기고 대사 실행을 만들지 않는다(BC-D007). 실행은
 * {@link ReconciliationRun}으로 돌려주며, 호출자(전용 실행기)가 한 스레드에서 단계별로 돌린다. 전체를 한 트랜잭션으로 묶지 않고,
 * 외부 포트 조회는 트랜잭션 밖에서, 중단은 생명주기 서비스의 방송별 트랜잭션에서 기존 비정상 중단 규칙으로 한다.
 */
@Service
public class BroadcastReconciliationService {

    static final int BATCH_SIZE = 100;

    private static final Logger log = LoggerFactory.getLogger(BroadcastReconciliationService.class);

    private final BroadcastRepository broadcasts;
    private final BroadcastLifecycleService lifecycle;
    private final ObjectProvider<ActiveStreamLookup> lookups;
    private final Clock clock;

    public BroadcastReconciliationService(BroadcastRepository broadcasts, BroadcastLifecycleService lifecycle,
                                          ObjectProvider<ActiveStreamLookup> lookups, Clock clock) {
        this.broadcasts = broadcasts;
        this.lifecycle = lifecycle;
        this.lookups = lookups;
        this.clock = clock;
    }

    /** 대사 실행을 만든다. 대상 스냅샷은 첫 단계에서 만들고 여기서는 DB·포트를 부르지 않는다. 구현체가 없으면 비어 있다. */
    public Optional<ReconciliationRun> start() {
        ActiveStreamLookup lookup = lookups.getIfAvailable();
        if (lookup == null) {
            log.warn("ActiveStreamLookup 구현체가 없어 기동 LIVE 대사를 건너뜁니다");
            return Optional.empty();
        }
        return Optional.of(new LiveReconciliationRun(lookup));
    }

    /** 실행 하나. 한 스레드에서만 단계를 부른다고 가정한다(전용 단일 스레드 실행기). */
    private final class LiveReconciliationRun implements ReconciliationRun {

        private final ActiveStreamLookup lookup;
        private final MaintenanceFailureTracker<UUID> failures = new MaintenanceFailureTracker<>("LIVE 대사", clock);
        private final TreeMap<Long, UUID> pending = new TreeMap<>(); // 방송 ID 순서
        private boolean initialized;

        private LiveReconciliationRun(ActiveStreamLookup lookup) {
            this.lookup = lookup;
        }

        @Override
        public void step() {
            if (!initialized) {
                broadcasts.findLiveTargets().forEach(target -> pending.put(target.broadcastId(), target.streamSessionId()));
                initialized = true;
            }
            if (pending.isEmpty()) {
                return;
            }
            dropVanishedTargets();
            List<ReconcileTarget> due = new ArrayList<>();
            for (Map.Entry<Long, UUID> entry : pending.entrySet()) {
                if (due.size() == BATCH_SIZE) {
                    break;
                }
                if (!failures.isExcluded(entry.getKey(), entry.getValue())) {
                    due.add(new ReconcileTarget(entry.getKey(), entry.getValue()));
                }
            }
            due.forEach(this::reconcile);
        }

        @Override
        public boolean isFinished() {
            return initialized && pending.isEmpty();
        }

        /** 더 이상 같은 세션의 LIVE가 아닌 대상(종료·중단·재연결·삭제)은 조회하지 않고 끝내며 실패 기록도 지운다. */
        private void dropVanishedTargets() {
            Map<Long, UUID> live = new HashMap<>();
            broadcasts.findLiveAmong(pending.keySet())
                    .forEach(target -> live.put(target.broadcastId(), target.streamSessionId()));
            pending.entrySet().removeIf(entry -> !entry.getValue().equals(live.get(entry.getKey())));
            failures.retainOnly(pending);
        }

        private void reconcile(ReconcileTarget target) {
            ActiveStreamStatus status;
            try {
                status = lookup.findActiveStream(target.broadcastId(), target.streamSessionId()); // 트랜잭션 밖
            } catch (RuntimeException ex) {
                fail(target, ex.getClass().getSimpleName());
                return;
            }
            if (status == null) { // 포트 계약 위반도 그 방송의 실패로만 다룬다(BC-D065 (1))
                fail(target, "null");
                return;
            }
            switch (status) {
                case ACTIVE -> done(target);
                case UNAVAILABLE -> fail(target, "UNAVAILABLE");
                case INACTIVE -> interrupt(target);
            }
        }

        /** 같은 세션의 LIVE만 중단된다(Entity interrupt 규칙, BC-D054 (2)). 그사이 바뀌었으면 변화 없음으로 끝난다. */
        private void interrupt(ReconcileTarget target) {
            try {
                BroadcastTransitionResult result = lifecycle.interrupt(target.broadcastId(), target.streamSessionId());
                if (result != BroadcastTransitionResult.CONFLICT) {
                    done(target);
                }
            } catch (RuntimeException ex) {
                fail(target, ex.getClass().getSimpleName());
            }
        }

        private void done(ReconcileTarget target) {
            pending.remove(target.broadcastId());
            failures.clear(target.broadcastId());
        }

        private void fail(ReconcileTarget target, String reason) {
            log.warn("LIVE 대사 실패: broadcastId={}, reason={}", target.broadcastId(), reason);
            if (failures.recordFailure(target.broadcastId(), target.streamSessionId())) {
                pending.remove(target.broadcastId()); // 포기: 상태는 그대로 두고 재시작 전까지 다시 하지 않는다
            }
        }
    }
}
