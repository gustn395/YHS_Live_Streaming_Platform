package com.yhs.livestreaming.broadcast.app.api;

import java.util.UUID;

/**
 * Streaming이 실제 송출 신호와 방송자 요청으로 방송 상태 전이를 요청하는 공개 계약(BC-D051·BC-D054·BC-D060).
 *
 * <p><b>호출 조건</b>: 모든 명령은 호출자 트랜잭션 밖에서만 부른다(BC-D053). 활성 트랜잭션 안에서 부르면
 * {@code org.springframework.transaction.IllegalTransactionStateException}이 그대로 던져지고 상태는 바뀌지 않는다. 명령은 자기
 * 트랜잭션을 commit까지 마친 뒤 결과를 돌려준다. 그래서 {@link BroadcastTransitionResult#CHANGED}를 받았으면 이미 커밋됐고,
 * {@link BroadcastTransitionResult#CONFLICT}를 받았으면 롤백됐다. 자동 재시도는 없으며 재시도는 호출자 책임이다(BC-D052).
 *
 * <p><b>전파되는 예외</b>: 예상하지 못한 시스템 예외는 결과 값으로 바꾸지 않고 그대로 던진다(BC-D050). 사용한 세션 이력 저장이 DB
 * 제약(UNIQUE·FK)에 걸리면 {@code org.springframework.dao.DataIntegrityViolationException}이 던져지고, 같은 트랜잭션의 상태 변경도
 * 롤백되며 이벤트는 소비되지 않는다(BC-D059 (4)).
 */
public interface BroadcastTransitionApi {

    /**
     * 송출 확인(실제 Publish 확인). 삭제 제외 조회 → 소유자 → 회원 ACTIVE → 상태 순서로 판정한다. READY이면 이 세션으로 LIVE가 되고
     * {@link BroadcastStartedEvent}를 낸다. INTERRUPTED이면 재연결이다: 마감 전({@code now < reconnectDeadlineAt})이고 이 방송에서 쓴 적
     * 없는 세션이면 LIVE가 되고 {@link BroadcastResumedEvent}를 내며, 현재 세션·이전에 쓴 세션·마감 이후는
     * {@link BroadcastTransitionResult#REJECTED}다(BC-D059). 트랜잭션 밖에서 호출해야 한다.
     */
    BroadcastTransitionResult confirmPublish(long broadcastId, long memberId, UUID streamSessionId);

    /**
     * 비정상 중단. 요청자·회원 상태는 보지 않고 송출 세션으로만 판정한다. 현재 세션의 LIVE만 INTERRUPTED가 되고(마감 = 중단 시각 +
     * 180초) {@link BroadcastInterruptedEvent}를 낸다. 트랜잭션 밖에서 호출해야 한다.
     */
    BroadcastTransitionResult interrupt(long broadcastId, UUID streamSessionId);

    /**
     * 명시적 종료. Streaming이 인증한 요청자 memberId로 삭제 제외 조회 → 소유자 순서로 판정하고 회원 ACTIVE는 보지 않는다(BC-D060).
     * LIVE·INTERRUPTED는 ENDED가 되고(먼저 커밋) {@link BroadcastEndedEvent}를 낸다. 이미 ENDED면
     * {@link BroadcastTransitionResult#ALREADY_APPLIED}(이벤트 없음), READY는 {@link BroadcastTransitionResult#REJECTED}다. 실제 송출
     * 종료는 이 명령이 CHANGED를 돌려준 뒤 Streaming이 한다(BC-D008). 트랜잭션 밖에서 호출해야 한다.
     */
    BroadcastTransitionResult end(long broadcastId, long memberId);
}
