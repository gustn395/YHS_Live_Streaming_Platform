package com.yhs.livestreaming.chat.domain;

/** 같은 회원·clientMessageId로 다시 온 전송을 기존 메시지와 비교한 결과(CH-D007). */
public enum RetryMatch {
    /** 방송과 정규화한 본문이 모두 같다. 새로 저장하지 않고 기존 메시지를 결과로 한다. */
    SAME,
    /** 방송이나 본문이 다르다. 충돌로 거부한다. */
    CONFLICT
}
