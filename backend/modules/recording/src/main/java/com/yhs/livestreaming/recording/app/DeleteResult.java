package com.yhs.livestreaming.recording.app;

/** 초과 파일 삭제 결과. */
public enum DeleteResult {
    DELETED,
    /** 이미 없다(앞선 삭제 뒤 DB 반영 전에 멈춘 경우 등). */
    MISSING,
    /** 마감할 때와 크기나 수정 시각이 다르다. 지우지 않았다. */
    CHANGED,
    /** 확인하거나 지우지 못했다. */
    FAILED
}
