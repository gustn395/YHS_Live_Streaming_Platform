package com.yhs.livestreaming.recording.domain;

/** 녹화를 중지했거나 허용하지 않은 이유(RC-D026 (8)). */
public enum StopReason {
    DURATION_LIMIT,
    SIZE_LIMIT,
    DISK_LOW,
    /** 용량 조회 실패(RC-D030 (4)). */
    DISK_UNKNOWN,
    UNSUPPORTED_CODEC
}
