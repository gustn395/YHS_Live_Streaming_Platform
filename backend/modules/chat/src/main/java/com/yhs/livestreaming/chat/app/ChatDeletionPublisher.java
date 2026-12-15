package com.yhs.livestreaming.chat.app;

/**
 * 커밋된 메시지 삭제를 방송 Topic에 알리는 포트(CH-D018·CH-D037). 유실될 수 있고 재시도하지 않으며, 같은 메시지의 새 메시지 전파보다
 * 먼저 도착할 수 있다(CH-D038). 구현은 out 계층이다.
 */
public interface ChatDeletionPublisher {

    void publishMessageDeleted(long broadcastId, long messageId);
}
