package com.yhs.livestreaming.broadcast.app;

import com.yhs.livestreaming.broadcast.app.api.BroadcastOverview;
import com.yhs.livestreaming.broadcast.app.api.StartedBroadcast;
import java.time.Instant;
import java.util.Collection;
import java.util.List;

/** 방송 정보 조회 저장소 포트(out 계층이 구현, BC-D080). 엔티티 대신 필요한 컬럼만 읽는다. */
public interface BroadcastInfoRepository {

    /** 논리 삭제되지 않은 방송의 표시 정보. 순서는 정하지 않는다. */
    List<BroadcastOverview> findOverviews(Collection<Long> broadcastIds);

    /**
     * 논리 삭제되지 않은 시작한 방송을 (시작 시각, 방송 ID) 오름차순으로 {@code limit}건. 커서보다 뒤이고 시작 시각이
     * {@code startedBefore} 미만인 것이다(BC-D082). 시각은 마이크로초로 정규화된 값을 받는다.
     */
    List<StartedBroadcast> findStarted(Instant afterStartedAt, long afterBroadcastId, Instant startedBefore, int limit);
}
