package com.yhs.livestreaming.chat.app;

import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import java.time.Instant;

/**
 * 커밋된 방송 상태 변경·삭제를 방송 Topic에 알리는 포트(CH-D028·CH-D030). 알림은 유실될 수 있는 보조 수단이고 재시도하지 않는다
 * (CH-D032). 구현은 out 계층이다.
 */
public interface ChatBroadcastNoticePublisher {

    /** {@code occurredAt}은 이벤트 값 그대로다. 순서 판정의 보조 정보이며 커밋 순서를 보장하지 않는다(CH-D029). */
    void publishStatusChanged(long broadcastId, BroadcastState status, Instant occurredAt);

    void publishDeleted(long broadcastId, Instant occurredAt);
}
