package com.yhs.livestreaming.recording.in;

import com.yhs.livestreaming.broadcast.app.api.BroadcastDeletedEvent;
import com.yhs.livestreaming.broadcast.app.api.BroadcastEndedEvent;
import com.yhs.livestreaming.broadcast.app.api.BroadcastInterruptedEvent;
import com.yhs.livestreaming.broadcast.app.api.BroadcastResumedEvent;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStartedEvent;
import com.yhs.livestreaming.recording.app.RecordingDeletionService;
import com.yhs.livestreaming.recording.app.RecordingInspectionService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 방송 이벤트 구독(RC-D026 (1), G-D019). 이벤트는 힌트다: 어느 방송을 볼지 알리고 검사를 앞당길 뿐, 여기서 녹화 상태를 바꾸지 않는다. 그래서
 * 중복되거나 순서가 바뀌거나 유실돼도 결과가 같다. 방송 처리 스레드에서 돌므로 DB·파일·외부 호출을 하지 않고, 실패를 밖으로 넘기지 않는다.
 */
@Component
@ConditionalOnProperty(prefix = "recording.inspection", name = "enabled", havingValue = "true", matchIfMissing = true)
public class RecordingBroadcastEventListener {

    private static final Logger log = LoggerFactory.getLogger(RecordingBroadcastEventListener.class);

    private final RecordingInspectionService service;
    private final RecordingDeletionService deletions;
    private final RecordingInspectionRunner runner;

    RecordingBroadcastEventListener(RecordingInspectionService service, RecordingDeletionService deletions,
                                    RecordingInspectionRunner runner) {
        this.service = service;
        this.deletions = deletions;
        this.runner = runner;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onStarted(BroadcastStartedEvent event) {
        watch(event.broadcastId());
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onResumed(BroadcastResumedEvent event) {
        watch(event.broadcastId());
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onInterrupted(BroadcastInterruptedEvent event) {
        isolate(event.broadcastId(), runner::wake);
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onEnded(BroadcastEndedEvent event) {
        isolate(event.broadcastId(), runner::wake);
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onDeleted(BroadcastDeletedEvent event) {
        isolate(event.broadcastId(), () -> {
            deletions.request(event.broadcastId());
            runner.wake();
        });
    }

    private void watch(long broadcastId) {
        isolate(broadcastId, () -> {
            service.watch(broadcastId);
            runner.wake();
        });
    }

    private static void isolate(long broadcastId, Runnable work) {
        try {
            work.run();
        } catch (RuntimeException ex) {
            log.warn("방송 이벤트로 녹화 검사를 앞당기지 못했다: broadcastId={}, type={}", broadcastId, ex.getClass().getName());
        }
    }
}
