package com.yhs.livestreaming.chat.domain;

/**
 * 메시지 유형. SYSTEM은 그 유형을 처음 만드는 Issue가 Flyway CHECK와 함께 더한다(CH-D010).
 */
public enum MessageType {
    /** 회원이 보낸 일반 메시지. */
    TEXT,
    /** 확정된 후원으로 서버가 만든 후원 메시지(CH-D071). */
    DONATION
}
