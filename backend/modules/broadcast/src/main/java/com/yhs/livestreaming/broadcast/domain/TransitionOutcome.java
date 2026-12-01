package com.yhs.livestreaming.broadcast.domain;

/**
 * 상태 전이 요청의 결과(BC-D019). {@link #CHANGED}만 상태를 바꾸고, 이벤트도 이때만 낸다(BC-D008). 나머지는 상태를 바꾸지 않은
 * "변화 없음"이며 사유를 구분한다.
 */
public enum TransitionOutcome {
    /** 상태가 바뀌었다. */
    CHANGED,
    /** 같은 요청이 이미 반영돼 있다(멱등 성공. 예: ENDED에 다시 종료, 같은 세션의 반복 시작·중단). */
    ALREADY_APPLIED,
    /** 현재 세션이 아니거나 이미 종료된 방송에 온 송출 신호라 무시했다(오래된 Hook). */
    STALE_IGNORED,
    /** 현재 상태·마감·세션 조건에서 허용되지 않는 전이다. */
    REJECTED
}
