package com.yhs.livestreaming.recording.domain;

/** 녹화를 중지했거나 허용하지 않은 이유(RC-D026 (8)). */
public enum StopReason {
    DURATION_LIMIT,
    SIZE_LIMIT,
    DISK_LOW,
    /** 용량 조회 실패(RC-D030 (4)). */
    DISK_UNKNOWN,
    UNSUPPORTED_CODEC,
    /** 다시보기의 집계 용량이 기준 이상이다(RC-D055). 신규 녹화에만 쓴다. */
    STORAGE_LIMIT
}
