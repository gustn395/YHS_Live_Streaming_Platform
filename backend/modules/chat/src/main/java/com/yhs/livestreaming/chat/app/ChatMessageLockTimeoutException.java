package com.yhs.livestreaming.chat.app;

/** 저장 잠금 대기 한도 초과(CH-D021, PostgreSQL SQLSTATE 55P03). 저장소 포트가 던지고 그 트랜잭션은 롤백된다. */
public class ChatMessageLockTimeoutException extends RuntimeException {

    public ChatMessageLockTimeoutException() {
        super("chat message lock timeout", null, false, false);
    }
}
