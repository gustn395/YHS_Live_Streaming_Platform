package com.yhs.livestreaming.broadcast.app.api;

/**
 * 공개 전이 명령의 업무 결과(BC-D050). {@link #CHANGED}만 상태를 바꾸고 이벤트를 낸다. 나머지는 상태·version을 바꾸지 않고 새
 * 이벤트도 없다. 예상하지 못한 시스템 예외(DB·회원 조회 장애 등)와 트랜잭션 호출 계약 위반(BC-D053)은 이 값으로 바꾸지 않고 전파한다.
 */
public enum BroadcastTransitionResult {
    /** 상태가 바뀌었다(커밋 완료). */
    CHANGED,
    /** 같은 요청이 이미 반영돼 있다(멱등 성공). */
    ALREADY_APPLIED,
    /** 현재 세션이 아니거나 이미 종료된 방송에 온 송출 신호라 무시했다(오래된 Hook). */
    STALE_IGNORED,
    /** 현재 상태·세션 조건에서 허용되지 않는 전이다. */
    REJECTED,
    /** 방송이 없거나 삭제됐다. */
    NOT_FOUND,
    /** 요청자가 방송 소유자가 아니다. */
    NOT_OWNER,
    /** 요청자가 활성(ACTIVE) 회원이 아니다. */
    MEMBER_INACTIVE,
    /** 다른 변경이 먼저 커밋돼 이 요청은 롤백됐다(낙관적 잠금 충돌, 자동 재시도 없음, BC-D052). */
    CONFLICT
}
