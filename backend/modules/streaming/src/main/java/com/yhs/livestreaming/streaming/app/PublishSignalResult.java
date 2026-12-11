package com.yhs.livestreaming.streaming.app;

/** 송출 신호 처리 결과(ST-D026 (2)·(3)). {@link #RETRY}만 다시 보내면 풀릴 수 있다. */
public enum PublishSignalResult {
    /** 처리했거나 거부가 확정됐거나 이 앱이 아는 송출 세션이 아니다. */
    HANDLED,
    /** 신호 형식이 틀렸거나 세션의 방송 경로와 다르다. 상태를 바꾸지 않았다. */
    INVALID,
    /** 같은 연결 식별자의 세션이 둘 이상이라 대상을 정할 수 없다. 상태를 바꾸지 않았다. */
    AMBIGUOUS,
    /** 동시 변경 충돌·시스템 예외. 다시 보내면 이어서 처리한다. */
    RETRY
}
