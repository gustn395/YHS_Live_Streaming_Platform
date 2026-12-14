package com.yhs.livestreaming.chat.out;

import com.yhs.livestreaming.chat.app.ChatMessageRepository;
import com.yhs.livestreaming.chat.domain.ChatMessage;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@link ChatMessageRepository}의 JPA·PostgreSQL 구현. PostgreSQL 전용 잠금은 이 계층에만 둔다(CH-D008 (6)).
 *
 * <p>{@link #append}는 호출자 트랜잭션 안에서 방송별 advisory lock({@link ChatMessageLockKey})을 먼저 얻고 그다음 INSERT해 ID를
 * 발급받는다(IDENTITY라 {@code persist} 때 INSERT한다). 잠금은 트랜잭션이 끝날 때 풀리므로, 같은 방송 안에서는 ID 순서와 커밋 순서가
 * 같다(CH-D008 (1)). 잠금 대기 시간 한도는 두지 않는다(CH-BE-04에서 정함).
 */
@Repository
public class ChatMessageRepositoryAdapter implements ChatMessageRepository {

    private final ChatMessageJpaRepository jpa;

    public ChatMessageRepositoryAdapter(ChatMessageJpaRepository jpa) {
        this.jpa = jpa;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public ChatMessage append(ChatMessage message) {
        if (message.getId() != null) {
            throw new IllegalArgumentException("이미 저장된 메시지다. messageId는 DB가 발급한다");
        }
        lockBroadcast(message.getBroadcastId());
        return jpa.saveAndFlush(message);
    }

    /** 같은 세션에서 다시 얻어도 막히지 않는다(트랜잭션 끝에 모두 풀린다). 그래서 {@link #append} 안의 재획득은 안전하다. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockBroadcast(long broadcastId) {
        jpa.acquireTransactionAdvisoryLock(ChatMessageLockKey.CLASS_ID, ChatMessageLockKey.objectId(broadcastId));
    }

    @Override
    public Optional<ChatMessage> findBySenderAndClientMessageId(long senderId, UUID clientMessageId) {
        return jpa.findBySenderIdAndClientMessageId(senderId, clientMessageId);
    }

    @Override
    public Optional<ChatMessage> findById(long id) {
        return jpa.findById(id);
    }

    @Override
    public List<ChatMessage> findHistory(long broadcastId, Long beforeMessageId, Instant expiryCutoff, int limit) {
        Limit max = Limit.of(limit);
        return beforeMessageId == null
                ? jpa.findLatestVisible(broadcastId, expiryCutoff, max)
                : jpa.findVisibleBefore(broadcastId, beforeMessageId, expiryCutoff, max);
    }
}
