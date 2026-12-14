package com.yhs.livestreaming.chat.app;

/** 전송 결과. {@link #DUPLICATE}는 같은 메시지의 재전송이라 저장·전파·오류 없이 끝났다는 뜻이다(조용한 성공, CH-D023 (2)). */
public enum ChatSendResult {
    SENT,
    DUPLICATE
}
