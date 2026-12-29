package com.yhs.livestreaming.recording.domain;

/** 공개를 보류한 이유(RC-D042). */
public enum HoldReason {
    /** 송출은 이어졌는데 영상이나 음성이 빠졌거나 파일이 손상됐다. */
    LOST,
    /** 빈 시간이 있지만 그때 송출이 있었는지나 원인을 확인할 수 없다. */
    UNDETERMINED,
    /** 구간마다 트랙 구성이 달라 복사 병합을 할 수 없다. 정상이나 손상으로 판정하지 않는다. */
    UNSUPPORTED_TRACKS
}
