package com.yhs.livestreaming.chat.app;

import com.yhs.livestreaming.chat.domain.ChatMessage;
import java.util.Optional;
import java.util.UUID;

/** 채팅 메시지 저장소 포트. 구현은 out 계층이다. */
public interface ChatMessageRepository {

    /**
     * 새 메시지를 저장하고 DB가 발급한 messageId를 가진 메시지를 돌려준다. 호출자 트랜잭션 안에서만 부른다(없으면 예외). 같은 방송의
     * 저장은 ID 발급 전에 줄 세워지므로 같은 방송 안에서 messageId 순서와 커밋 순서가 같다(CH-D008). STOMP 전파 순서는 보장하지 않는다.
     * 같은 회원·clientMessageId 확인(CH-D007)은 호출자가 {@link #lockBroadcast}를 먼저 부른 뒤 한다.
     */
    ChatMessage append(ChatMessage message);

    /**
     * 같은 방송 저장 잠금을 호출자 트랜잭션이 끝날 때까지 잡는다(없으면 예외). 멱등 판정이 동시 재전송과 경쟁하지 않도록 호출자는
     * "잠금 → {@link #findBySenderAndClientMessageId} → {@link ChatMessage#matchRetry} → 없을 때만 {@link #append}" 순서를
     * 지킨다(CH-D007 (2)). 이 잠금은 방송 단위라 다른 방송에서 같은 멱등 키가 동시에 오면 막지 못하고 UNIQUE 위반이 난다. 그 위반의 충돌
     * 변환과 롤백은 CH-BE-04가 처리·검증한다. 멱등 키 전용 잠금은 두지 않는다.
     */
    void lockBroadcast(long broadcastId);

    /** 멱등 키로 기존 메시지를 찾는다(논리 삭제된 메시지 포함). */
    Optional<ChatMessage> findBySenderAndClientMessageId(long senderId, UUID clientMessageId);

    Optional<ChatMessage> findById(long id);
}
