package com.yhs.livestreaming.streaming.app;

/** 미디어 서버에 송출 연결 종료를 요청한 결과(ST-D038). */
public enum MediaKickResult {
    /** 종료를 확인했다(종료를 받아들였거나 그 연결이 이미 없다). */
    STOPPED,
    /** 확인하지 못했고 다시 시도할 수 있다(연결 실패·Timeout·5xx). */
    RETRYABLE,
    /** 확인하지 못했고 다시 시도해도 같다(그 밖의 응답). */
    FAILED
}
