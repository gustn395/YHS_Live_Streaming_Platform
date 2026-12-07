package com.yhs.livestreaming.streaming.app;

/** 새 송출 세션 요청의 결과(ST-D012). 응답 코드로 바꾸는 일은 송출 준비 API(ST-BE-04)가 한다. */
public enum StreamSessionOpenResult {
    /** 새 PREPARING 세션을 만들었다. 있던 PREPARING은 같은 트랜잭션에서 닫혔다(만료 전 CLOSED, 만료 FAILED). */
    CREATED,
    /** 같은 방송에 CONNECTING·ACTIVE·STOPPING 세션이 있어 거부했다. 아무것도 바꾸지 않았다. */
    IN_USE,
    /** 동시 요청과 경쟁해 졌다(낙관적 잠금 충돌 또는 방송당 유효 세션 부분 UNIQUE 위반). 아무것도 바꾸지 않았다. */
    CONFLICT
}
