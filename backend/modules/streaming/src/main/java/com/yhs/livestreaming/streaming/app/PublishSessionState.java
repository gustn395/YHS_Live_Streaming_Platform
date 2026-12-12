package com.yhs.livestreaming.streaming.app;

/** 미디어 서버에서 본 송출 연결의 상태(ST-D015 (2)). */
public enum PublishSessionState {
    /** 연결이 성립해 지금 송출 중이다. */
    PUBLISHING,
    /** 미디어 서버가 그 연결이 없다고 정상 응답했다. */
    ABSENT,
    /** 응답은 받았지만 판정할 수 없다(응답 이상·연결 미성립 등). 비활성으로 보지 않는다. */
    UNKNOWN,
    /** 미디어 서버 장애로 조회하지 못했다(연결 실패·Timeout·5xx, ST-D043). 비활성으로 보지 않는다. */
    UNAVAILABLE
}
