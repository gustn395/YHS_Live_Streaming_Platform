package com.yhs.livestreaming.chat.app;

/** 저장이 커밋된 메시지를 방송 Topic에 전파하는 포트(CH-D018). 구현은 out 계층이다. */
public interface ChatMessagePublisher {

    void publish(ChatHistoryItem message);
}
