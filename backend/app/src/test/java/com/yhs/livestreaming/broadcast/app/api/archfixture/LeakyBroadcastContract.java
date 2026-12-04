package com.yhs.livestreaming.broadcast.app.api.archfixture;

import com.yhs.livestreaming.broadcast.domain.BroadcastStatus;

/** 테스트 전용: 공개 계약이 내부 도메인 타입을 노출하는 위반을 검출한다. */
public interface LeakyBroadcastContract {

    BroadcastStatus statusOf(long broadcastId);
}
