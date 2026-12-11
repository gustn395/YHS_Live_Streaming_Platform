package com.yhs.livestreaming.streaming.app;

import com.yhs.livestreaming.streaming.domain.StreamSessionStatus;
import java.util.UUID;

/**
 * 실제 연결이 없는 옛 송출 세션의 대체 대상. 트랜잭션 밖에서 MediaMTX 정상 404를 확인한 세션의 ID·상태·연결 식별자다. 쓰기 트랜잭션은 이
 * 값들을 다시 확인하고 하나라도 다르면 대체하지 않는다.
 *
 * @param reconnect false면 송출 준비(ST-D023): 자격증명이 만료된 CONNECTING만 대체한다. true면 재연결(ST-D033): CONNECTING(만료와
 *                  무관)·ACTIVE를 대체하고, 그사이 다른 요청이 만든 PREPARING은 대체하지 않는다.
 */
public record SessionReplacement(UUID sessionId, StreamSessionStatus status, String connectionId, boolean reconnect) {

    public SessionReplacement {
        if (status != StreamSessionStatus.CONNECTING && status != StreamSessionStatus.ACTIVE) {
            throw new IllegalArgumentException("only CONNECTING or ACTIVE sessions can be replaced");
        }
        if (status == StreamSessionStatus.ACTIVE && !reconnect) {
            throw new IllegalArgumentException("only reconnect can replace an ACTIVE session");
        }
    }
}
