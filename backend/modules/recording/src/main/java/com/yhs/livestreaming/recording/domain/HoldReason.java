package com.yhs.livestreaming.recording.domain;

/** 공개를 보류한 이유(RC-D042). */
public enum HoldReason {
    /** 송출은 이어졌는데 영상이나 음성이 빠졌거나 파일이 손상됐다. */
    LOST,
    /** 빈 시간이 있지만 그때 송출이 있었는지나 원인을 확인할 수 없다. */
    UNDETERMINED,
    /** 구간마다 트랙 구성이 다르거나 H.264가 아닌 영상이 있어 복사 병합을 할 수 없다. 정상이나 손상으로 판정하지 않는다. */
    UNSUPPORTED_TRACKS,
    /** 경계를 정하지 못했고, 중지 전에 시작했음이 확실한 파일이 없다. 영상을 검사하기 전의 판정이다(RC-D061 (3)). */
    BOUNDARY_UNKNOWN
}
