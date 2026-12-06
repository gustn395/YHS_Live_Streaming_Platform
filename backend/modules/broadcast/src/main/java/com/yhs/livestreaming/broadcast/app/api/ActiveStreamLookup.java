package com.yhs.livestreaming.broadcast.app.api;

import java.util.UUID;

/**
 * 재시작 상태 대사에 쓰는 활성 송출 조회 포트(BC-D007·BC-D057). broadcast가 정의하고 Streaming이 구현한다. 호출은 대사 작업
 * (BC-W10)에서 하며, 구현체가 없어도 앱은 기동한다.
 */
public interface ActiveStreamLookup {

    /** 방송의 실제 활성 송출 여부. 장애·Timeout·조회 실패는 {@link ActiveStreamStatus#UNAVAILABLE}이며 비활성으로 보지 않는다. */
    ActiveStreamStatus findActiveStream(long broadcastId, UUID streamSessionId);
}
