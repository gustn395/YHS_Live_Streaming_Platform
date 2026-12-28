package com.yhs.livestreaming.recording.app;

/** 녹화 중지 설정의 적용·제거 결과. */
public enum ControlResult {
    /** 원하는 상태임을 응답으로 확인했다. */
    DONE,
    /** 우리가 만들지 않은 경로 설정이 있어 건드리지 않았다. */
    FOREIGN,
    /** 응답은 받았지만 처리되지 않았다. */
    FAILED,
    /** 연결 실패·Timeout·5xx. 처리됐는지 모른다. */
    UNAVAILABLE
}
