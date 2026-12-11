package com.yhs.livestreaming.streaming.app;

import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.streaming.domain.StreamSessionStatus;
import org.springframework.stereotype.Service;

/**
 * 공개 재생 정보(ST-D031)와 송출 상태(ST-D032) 조회. MediaMTX를 부르지 않는다. 방송 상태와 송출 세션은 서로 다른 트랜잭션에서 커밋되므로
 * 일시적으로 어긋날 수 있고, 맞추지 않고 읽은 대로 돌려준다.
 */
@Service
public class StreamPlaybackService {

    private final BroadcastQueryApi broadcasts;
    private final StreamSessionRepository sessions;
    private final PublishProperties properties;

    StreamPlaybackService(BroadcastQueryApi broadcasts, StreamSessionRepository sessions, PublishProperties properties) {
        this.broadcasts = broadcasts;
        this.sessions = sessions;
        this.properties = properties;
    }

    public StreamPlayback playback(long broadcastId) {
        BroadcastStatusView broadcast = find(broadcastId);
        String playbackUrl = PlaybackPolicy.isViewable(broadcast.status())
                ? properties.playbackUrl(broadcast.streamPathId()) : null;
        return new StreamPlayback(broadcastId, broadcast.status(), playbackUrl);
    }

    public StreamStatus status(long broadcastId) {
        BroadcastStatusView broadcast = find(broadcastId);
        boolean publishConfirmed = sessions.findValidByBroadcastId(broadcastId)
                .filter(session -> session.getStatus() == StreamSessionStatus.ACTIVE)
                .isPresent();
        return new StreamStatus(broadcastId, broadcast.status(), publishConfirmed);
    }

    private BroadcastStatusView find(long broadcastId) {
        return broadcasts.findStatus(broadcastId).orElseThrow(() -> new BusinessException(
                StreamingErrorCode.BROADCAST_NOT_FOUND, StreamingErrorCode.BROADCAST_NOT_FOUND.detail()));
    }
}
