package com.yhs.livestreaming.recording.domain;

/** 마지막 포함 대상 파일의 경계 상태(RC-D034 (2)). */
public enum BoundaryState {
    /** 중지를 요청하지 않았다. 모든 파일이 포함 대상이다. */
    NOT_REQUESTED,
    /** 포함 대상이 없다. 모든 파일이 초과 파일이다. */
    NONE,
    /** 어디까지 포함인지 모른다. 병합하거나 지우지 않는다. */
    UNDETERMINED,
    /** 마지막 포함 대상 파일이 정해졌다. */
    DETERMINED
}
