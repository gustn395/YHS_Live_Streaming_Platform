package com.yhs.livestreaming.recording.domain;

/** 녹화 진행 단계(RC-D026 (1)). 처리·공개·실패·삭제 상태는 담당 작업이 더한다. */
public enum RecordingStatus {
    /** 녹화 중이거나 포함 대상 구간이 남아 있다. 중지됐어도 "일부 녹화"면 이 상태다. */
    RECORDING,
    /** 녹화 불가가 확정됐다. 포함 대상 구간이 없다. */
    UNAVAILABLE
}
