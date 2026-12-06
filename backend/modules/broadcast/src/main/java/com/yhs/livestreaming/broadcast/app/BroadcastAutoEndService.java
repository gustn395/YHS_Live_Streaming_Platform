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
 * 처리해 한 방송의 실패가 다른 방송을 막지 않는다(BC-D065 (1)). 한 주기에 최대 {@value #BATCH_SIZE}건이며, 백오프·포기 대상은 정렬
 * 순서대로 읽으며 건너뛴다(BC-D066·BC-D067). 낙관적 잠금 충돌은 다른 변경이 이긴 것이라 실패로 세지 않는다.
 */
@Service
public class BroadcastAutoEndService {

    /** 한 주기에 종료를 시도하는 최대 건수(BC-D066 (1)). 건너뛴 대상은 세지 않는다. */
    static final int BATCH_SIZE = 100;
    /** 한 번에 읽는 행 수. 처리 상한과 달리 읽기 단위라, 건너뛸 대상이 많으면 한 주기에 여러 페이지를 읽는다. */
    static final int PAGE_SIZE = 100;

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

    /**
     * 한 주기. 실행 스레드에서 예외를 던질 수 있으며(조회 실패 등), 호출자(스케줄러)가 로그로 남기고 다음 주기를 이어 간다.
     *
     * <p>대상은 마감·ID 순서로 페이지 단위로 읽고(keyset, 마지막으로 읽은 행 기준), 백오프 중이거나 포기한 (방송 ID, 마감)은 건너뛴다.
     * 건너뛴 대상은 처리 상한(100건)에 세지 않으므로 앞쪽에 제외 대상이 쌓여도 뒤의 대상이 처리된다(BC-D067). 조회 기준 시각과 제외
     * 목록은 주기 시작 때 고정한다. 페이지 조회는 각각 짧은 읽기이고 종료는 방송마다 자기 트랜잭션이라, 한 주기를 쓰기 트랜잭션으로
     * 묶지 않는다.
     */
    public void runOnce() {
        Instant now = Instant.now(clock);
        forgetVanishedTargets();
        Map<Long, Instant> excluded = failures.excludedTargets();
        int processed = 0;
        ExpiryTarget cursor = null;
        while (processed < BATCH_SIZE) {
            List<ExpiryTarget> page = broadcasts.findExpiredInterrupted(now, cursor, PAGE_SIZE);
            for (ExpiryTarget target : page) {
                cursor = target;
                if (target.reconnectDeadlineAt().equals(excluded.get(target.broadcastId()))) {
                    continue;
                }
                expire(target);
                if (++processed == BATCH_SIZE) {
                    break;
                }
            }
            if (page.size() < PAGE_SIZE) {
                break;
            }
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

    /** 건너뛰는 대상도 종료·삭제·새 중단 주기로 사라졌으면 기록을 지운다(④ 조건). */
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
}
