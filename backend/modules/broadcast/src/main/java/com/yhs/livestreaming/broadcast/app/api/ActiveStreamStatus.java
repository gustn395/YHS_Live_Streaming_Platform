package com.yhs.livestreaming.broadcast.app.api;

/** 활성 송출 조회 결과 3가지(BC-D007). */
public enum ActiveStreamStatus {
    ACTIVE,
    INACTIVE,
    /** 조회 불가(MediaMTX 장애·Timeout·조회 실패). 방송 상태를 바꾸는 근거로 쓰지 않는다. */
    UNAVAILABLE
}
