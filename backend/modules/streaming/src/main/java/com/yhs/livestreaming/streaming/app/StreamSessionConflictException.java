package com.yhs.livestreaming.streaming.app;

/**
 * 저장소 포트의 예상된 경쟁(ST-D012): 같은 세션을 다른 트랜잭션이 먼저 바꿨거나(낙관적 잠금), 같은 방송에 유효 세션이 이미 생겼다(부분
 * UNIQUE). out 계층이 영속성 예외를 판정해 던지고, app은 이 예외만 결과로 바꾼다. 메시지에 세션 값(자격증명 해시 등)을 넣지 않는다.
 */
public class StreamSessionConflictException extends RuntimeException {

    public StreamSessionConflictException(Throwable cause) {
        super("송출 세션 경쟁 충돌", cause);
    }
}
