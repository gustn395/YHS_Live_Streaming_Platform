package com.yhs.livestreaming.recording.domain;

/** 후처리 단계. 실패한 곳을 남긴다(RC-D045 (3)). */
public enum ProcessStage {
    INSPECT, MERGE, VERIFY, CONFIRM
}
