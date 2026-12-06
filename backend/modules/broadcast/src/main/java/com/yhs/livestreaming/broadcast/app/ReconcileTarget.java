package com.yhs.livestreaming.broadcast.app;

import java.util.UUID;

/** LIVE 대사 대상(BC-D063): 방송 ID와 대상을 만들 때 읽은 현재 세션. 실패 기록은 이 쌍으로 구분한다(BC-D065 (4)). */
public record ReconcileTarget(long broadcastId, UUID streamSessionId) {
}
