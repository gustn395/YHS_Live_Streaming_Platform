package com.yhs.livestreaming.recording.app;

/** 녹화 Hook 처리 결과. RETRY만 다시 보내면 풀릴 수 있다. */
public enum HookResult {
    HANDLED,
    /** 형식이 틀렸거나 송출 경로와 파일이 맞지 않는다. */
    INVALID,
    /** 경로에 맞는 방송이 없다. 녹화를 만들지 않고 파일은 정리 대상으로 남긴다(RC-D033 (5)). */
    UNMAPPED,
    /** 방송이 아직 시작 전이거나 파일을 확인하지 못했다. */
    RETRY
}
