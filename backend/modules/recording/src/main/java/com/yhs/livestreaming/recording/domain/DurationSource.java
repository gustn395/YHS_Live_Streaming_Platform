package com.yhs.livestreaming.recording.domain;

/** 구간 길이의 출처(RC-D033 (4)). 확정값은 파일을 검증하는 RC-BE-04가 더한다. */
public enum DurationSource {
    /** 완료 Hook이 보낸 길이. */
    HOOK,
    /** 수정 시각에서 시작 시각을 뺀 추정. */
    ESTIMATED
}
