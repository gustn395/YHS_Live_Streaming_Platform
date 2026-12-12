package com.yhs.livestreaming.streaming.app;

import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import com.yhs.livestreaming.global.error.BusinessException;
import java.util.OptionalInt;
import org.springframework.stereotype.Service;

/**
 * 공개 시청자 수 조회(ST-D047). 요청마다 방송 상태를 한 번 읽고 그 값을 캐시보다 우선한다: LIVE·INTERRUPTED만 캐시·MediaMTX 집계를
 * 쓰고 그 밖은 0이다(남은 연결의 종료를 보장하지 않는다). 트랜잭션을 열지 않으므로 MediaMTX 집계와 대기는 DB 트랜잭션 밖이다. 상태를 다시
 * 읽거나 잠그지 않으므로 상태를 읽은 뒤 바뀐 것은 다음 요청에 반영된다.
 */
@Service
public class ViewerCountService {

    private final BroadcastQueryApi broadcasts;
    private final MediaViewerCounter counter;
    private final ViewerCountCache cache;

    ViewerCountService(BroadcastQueryApi broadcasts, MediaViewerCounter counter, ViewerCountCache cache) {
        this.broadcasts = broadcasts;
        this.counter = counter;
        this.cache = cache;
    }

    public ViewerCount count(long broadcastId) {
        BroadcastStatusView broadcast = broadcasts.findStatus(broadcastId).orElseThrow(() -> new BusinessException(
                StreamingErrorCode.BROADCAST_NOT_FOUND, StreamingErrorCode.BROADCAST_NOT_FOUND.detail()));
        if (!PlaybackPolicy.isViewable(broadcast.status())) {
            return new ViewerCount(broadcastId, 0);
        }
        OptionalInt viewers = cache.get(broadcastId, () -> counter.countViewers(broadcast.streamPathId()));
        return new ViewerCount(broadcastId, viewers.isPresent() ? viewers.getAsInt() : null);
    }
}
