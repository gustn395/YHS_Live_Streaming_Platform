package com.yhs.livestreaming.chat.app;

import com.yhs.livestreaming.chat.domain.ChatMessage;
import com.yhs.livestreaming.member.app.api.MemberQueryApi;
import com.yhs.livestreaming.member.app.api.MemberSummary;
import java.util.Optional;
import org.slf4j.Logger;

/**
 * 저장이 커밋된 메시지를 닉네임을 조회해 방송 Topic에 전파한다. 실패(닉네임 조회 실패 포함)는 저장 실패가 아니므로 던지지 않고, 방송 ID·메시지
 * ID만 부른 쪽의 로그에 WARN으로 남긴다. 본문·예외 메시지는 남기지 않는다(CH-D024).
 */
final class ChatMessagePropagator {

    private final MemberQueryApi members;
    private final ChatMessagePublisher publisher;
    private final Logger log;

    ChatMessagePropagator(MemberQueryApi members, ChatMessagePublisher publisher, Logger log) {
        this.members = members;
        this.publisher = publisher;
        this.log = log;
    }

    void propagate(ChatMessage message) {
        try {
            Optional<String> nickname = members.findById(message.getSenderId()).map(MemberSummary::nickname);
            if (nickname.isEmpty()) {
                logFailure(message);
                return;
            }
            publisher.publish(ChatHistoryItem.of(message, nickname.get()));
        } catch (RuntimeException failure) {
            logFailure(message); // 예외 메시지·스택에 본문이 섞일 수 있어 남기지 않는다
        }
    }

    private void logFailure(ChatMessage message) {
        log.warn("chat message propagation failed after commit: broadcastId={}, messageId={}",
                message.getBroadcastId(), message.getId());
    }
}
