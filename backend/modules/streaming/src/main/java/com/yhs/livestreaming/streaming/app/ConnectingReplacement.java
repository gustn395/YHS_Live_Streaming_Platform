package com.yhs.livestreaming.streaming.app;

import java.util.UUID;

/**
 * CONNECTING 고착 대체 대상(ST-D023 (2)·(3)). 트랜잭션 밖에서 MediaMTX 정상 404를 확인한 세션의 ID와 연결 식별자다. 쓰기 트랜잭션은 이
 * 두 값과 상태(CONNECTING)·만료를 다시 확인하고 하나라도 다르면 대체하지 않는다.
 */
public record ConnectingReplacement(UUID sessionId, String connectionId) {
}
