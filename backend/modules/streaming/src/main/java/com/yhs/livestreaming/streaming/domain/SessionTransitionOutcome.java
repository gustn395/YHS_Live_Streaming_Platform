package com.yhs.livestreaming.streaming.domain;

/**
 * 송출 세션 전이 요청의 결과(ST-D011). {@link #CHANGED}만 상태를 바꾼다. 같은 신호 반복의 멱등 처리는 전이를 부르는 쪽이
 * 정한다([ST-U02], ST-BE-05).
 */
public enum SessionTransitionOutcome {
    /** 상태가 바뀌었다. */
    CHANGED,
    /** 현재 상태에서 허용되지 않는 전이라 아무것도 바꾸지 않았다. */
    REJECTED
}
