package com.yhs.livestreaming.broadcast.app;

import com.yhs.livestreaming.broadcast.app.api.BroadcastTransitionResult;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 재연결 마감이 지난 방송의 자동 종료 한 주기(BC-D062). 전체를 한 트랜잭션으로 묶지 않고, 방송마다 생명주기 서비스의 자기 트랜잭션으로
 * 처리해 한 방송의 실패가 다른 방송을 막지 않는다(BC-D065 (1)). 한 주기에 최대 {@value #BATCH_SIZE}건이며, 백오프·포기 대상은 조회
 * 조건으로 뺀다(BC-D066). 낙관적 잠금 충돌은 다른 변경이 이긴 것이라 실패로 세지 않는다.
 */
@Service
public class BroadcastAutoEndService {

    static final int BATCH_SIZE = 100;

    private static final Logger log = LoggerFactory.getLogger(BroadcastAutoEndService.class);

    private final BroadcastRepository broadcasts;
    private final BroadcastLifecycleService lifecycle;
    private final Clock clock;
    private final MaintenanceFailureTracker<Instant> failures;

    public BroadcastAutoEndService(BroadcastRepository broadcasts, BroadcastLifecycleService lifecycle, Clock clock) {
        this.broadcasts = broadcasts;
        this.lifecycle = lifecycle;
        this.clock = clock;
        this.failures = new MaintenanceFailureTracker<>("자동 종료", clock);
    }

    /** 한 주기. 실행 스레드에서 예외를 던질 수 있으며(조회 실패 등), 호출자(스케줄러)가 로그로 남기고 다음 주기를 이어 간다. */
    public void runOnce() {
        forgetVanishedTargets();
        List<ExpiryTarget> targets = broadcasts.findExpiredInterrupted(Instant.now(clock), excludedTargets(), BATCH_SIZE);
        for (ExpiryTarget target : targets) {
            expire(target);
        }
    }

    private void expire(ExpiryTarget target) {
        try {
            BroadcastTransitionResult result = lifecycle.expireIfDue(target.broadcastId(),
                    target.reconnectDeadlineAt());
            if (result != BroadcastTransitionResult.CONFLICT) {
                failures.clear(target.broadcastId());
            }
        } catch (RuntimeException ex) {
            // 커밋 여부가 불명확할 수 있다. 다음 시도는 최신 상태를 다시 읽어 판정한다(BC-D065 (5)).
            log.warn("방송 자동 종료 실패: broadcastId={}, error={}", target.broadcastId(), ex.getClass().getSimpleName());
            failures.recordFailure(target.broadcastId(), target.reconnectDeadlineAt());
        }
    }

    /** 조회에서 빠진 대상도 종료·삭제·새 중단 주기로 사라졌으면 기록을 지운다(④ 조건). */
    private void forgetVanishedTargets() {
        Set<Long> tracked = failures.trackedIds();
        if (tracked.isEmpty()) {
            return;
        }
        Map<Long, Instant> current = new HashMap<>();
        broadcasts.findInterruptedAmong(tracked)
                .forEach(target -> current.put(target.broadcastId(), target.reconnectDeadlineAt()));
        failures.retainOnly(current);
    }

    private List<ExpiryTarget> excludedTargets() {
        return failures.excludedTargets().entrySet().stream()
                .map(entry -> new ExpiryTarget(entry.getKey(), entry.getValue()))
                .toList();
    }
}
