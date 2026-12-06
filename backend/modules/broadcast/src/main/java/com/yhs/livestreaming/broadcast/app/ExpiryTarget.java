package com.yhs.livestreaming.broadcast.app;

import java.time.Instant;

/** 자동 종료 대상(BC-D062). 실패 기록·조회 제외는 방송 ID와 그 중단 주기의 마감 쌍으로 구분한다(BC-D065 (4)·BC-D067 (2)). */
public record ExpiryTarget(long broadcastId, Instant reconnectDeadlineAt) {
}
