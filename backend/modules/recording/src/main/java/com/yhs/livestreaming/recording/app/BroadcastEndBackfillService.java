package com.yhs.livestreaming.recording.app;

import com.yhs.livestreaming.broadcast.app.api.BroadcastInfoQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastOverview;
import com.yhs.livestreaming.recording.app.ReplayRepository.Unfilled;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 이전 버전의 Backend가 공개해 방송 종료 시각이 없는 녹화를 채운다(RC-D081). 채우기 전에는 공개 조회에 나오지 않는다. 행마다 따로 저장하므로
 * 어디서 멈춰도 다음 회차가 남은 것만 이어서 한다. 한 스레드에서만 부른다.
 */
@Service
public class BroadcastEndBackfillService {

    private static final Logger log = LoggerFactory.getLogger(BroadcastEndBackfillService.class);

    private final ReplayRepository replays;
    private final BroadcastInfoQueryApi broadcasts;
    private volatile boolean stopping;

    public BroadcastEndBackfillService(ReplayRepository replays, BroadcastInfoQueryApi broadcasts) {
        this.replays = replays;
        this.broadcasts = broadcasts;
    }

    /**
     * 시작할 때 정한 ID까지 순서대로 한 번씩만 지나간다. 채울 수 없는 행(삭제된 방송)은 두고 넘어가므로 뒤를 막지 않는다.
     *
     * @return 실패한 묶음이 없으면 참. 채울 수 없는 행이 남은 것은 실패가 아니다
     */
    public boolean runOnce() {
        long maxId = replays.findMaxUnfilledId();
        if (maxId == 0) {
            return true;
        }
        int filled = 0;
        int failedBatches = 0;
        long afterId = 0;
        while (!stopping) {
            List<Unfilled> batch = replays.findUnfilled(afterId, maxId, BroadcastInfoQueryApi.MAX_BATCH_SIZE);
            if (batch.isEmpty()) {
                break;
            }
            afterId = batch.get(batch.size() - 1).recordingId();
            try {
                filled += fill(batch);
            } catch (RuntimeException ex) {
                failedBatches++;
                log.warn("방송 종료 시각을 채우지 못했다. 다음 묶음을 계속한다: recordingId={}~{}, type={}",
                        batch.get(0).recordingId(), afterId, ex.getClass().getName());
            }
        }
        log.info("공개 녹화의 방송 종료 시각을 채웠다: filled={}, remaining={}, failedBatches={}, stopped={}", filled,
                replays.countUnfilled(), failedBatches, stopping);
        return failedBatches == 0;
    }

    private int fill(List<Unfilled> batch) {
        Map<Long, Instant> endedAt = new HashMap<>();
        for (BroadcastOverview broadcast : broadcasts.findOverviews(batch.stream().map(Unfilled::broadcastId).toList())) {
            if (broadcast.endedAt() != null) {
                endedAt.put(broadcast.broadcastId(), broadcast.endedAt());
            }
        }
        int filled = 0;
        for (Unfilled row : batch) {
            Instant ended = endedAt.get(row.broadcastId());
            if (ended != null && replays.fillBroadcastEndedAt(row.recordingId(), ended)) {
                filled++;
            }
        }
        return filled;
    }

    /** 진행 중인 묶음까지만 하고 끝낸다. */
    public void stop() {
        stopping = true;
    }
}
