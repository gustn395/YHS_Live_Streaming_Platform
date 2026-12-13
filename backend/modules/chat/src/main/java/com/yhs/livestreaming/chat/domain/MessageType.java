package com.yhs.livestreaming.chat.domain;

/**
 * 메시지 유형. 지금은 일반 메시지(TEXT)만 있다. SYSTEM·DONATION은 그 유형을 처음 만드는 Issue가 Flyway CHECK·컬럼과 함께 더한다
 * (CH-D010).
 */
public enum MessageType {
    TEXT
}
