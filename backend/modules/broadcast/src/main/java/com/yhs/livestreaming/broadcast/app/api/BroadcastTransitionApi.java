package com.yhs.livestreaming.broadcast.app.api;

import java.util.UUID;

/**
 * Streaming이 실제 송출 신호로 방송 상태 전이를 요청하는 공개 계약(BC-D051·BC-D054).
 *
 * <p><b>호출 조건</b>: 두 명령은 호출자 트랜잭션 밖에서만 부른다(BC-D053). 활성 트랜잭션 안에서 부르면
 * {@code org.springframework.transaction.IllegalTransactionStateException}이 그대로 던져지고 상태는 바뀌지 않는다. 명령은 자기
 * 트랜잭션을 commit까지 마친 뒤 결과를 돌려준다. 그래서 {@link BroadcastTransitionResult#CHANGED}를 받았으면 이미 커밋됐고,
 * {@link BroadcastTransitionResult#CONFLICT}를 받았으면 롤백됐다. 자동 재시도는 없으며 재시도는 호출자 책임이다(BC-D052).
 */
public interface BroadcastTransitionApi {

    /**
     * 송출 확인(실제 Publish 확인). 삭제 제외 조회 → 소유자 → 회원 ACTIVE → 상태 순서로 판정한다. READY이면 이 세션으로 LIVE가 되고
     * {@link BroadcastStartedEvent}를 낸다. INTERRUPTED는 재연결 판정(BC-W09) 전까지 {@link BroadcastTransitionResult#REJECTED}다.
     * 트랜잭션 밖에서 호출해야 한다.
     */
    BroadcastTransitionResult confirmPublish(long broadcastId, long memberId, UUID streamSessionId);

    /**
     * 비정상 중단. 요청자·회원 상태는 보지 않고 송출 세션으로만 판정한다. 현재 세션의 LIVE만 INTERRUPTED가 되고(마감 = 중단 시각 +
     * 180초) {@link BroadcastInterruptedEvent}를 낸다. 트랜잭션 밖에서 호출해야 한다.
     */
    BroadcastTransitionResult interrupt(long broadcastId, UUID streamSessionId);
}
