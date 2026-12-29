package com.yhs.livestreaming.recording.domain;

/** 후처리 단계. 실패한 곳을 남긴다(RC-D045 (3)). */
public enum ProcessStage {
    INSPECT, MERGE, VERIFY, CONFIRM,
    /** 올릴 결과가 없거나 검증할 때와 다르거나, 같은 이름의 다른 객체가 있다(RC-D053 (3)). */
    UPLOAD
}
