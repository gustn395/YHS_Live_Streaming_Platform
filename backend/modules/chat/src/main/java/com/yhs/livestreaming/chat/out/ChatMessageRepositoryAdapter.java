package com.yhs.livestreaming.chat.out;

import com.yhs.livestreaming.chat.app.ChatMessageIdConflictException;
import com.yhs.livestreaming.chat.app.ChatMessageLockTimeoutException;
import com.yhs.livestreaming.chat.app.ChatMessageProperties;
import com.yhs.livestreaming.chat.app.ChatMessageRepository;
import com.yhs.livestreaming.chat.domain.ChatMessage;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@link ChatMessageRepository}의 JPA·PostgreSQL 구현. PostgreSQL 전용 잠금·설정·오류 판정은 이 계층에만 둔다(CH-D008 (6), CH-D021 (2)).
 *
 * <p>{@link #append}는 호출자 트랜잭션 안에서 방송별 advisory lock({@link ChatMessageLockKey})을 먼저 얻고 그다음 INSERT해 ID를
 * 발급받는다(IDENTITY라 {@code persist} 때 INSERT한다). 잠금은 트랜잭션이 끝날 때 풀리므로, 같은 방송 안에서는 ID 순서와 커밋 순서가
 * 같다(CH-D008 (1)).
 *
 * <p>잠금 대기 한도(CH-D021): 잠금 전에 이 트랜잭션의 {@code lock_timeout}을 {@code chat.message.lock-timeout}으로 정한다. 잠금이나
 * INSERT(같은 멱등 키를 커밋하지 않은 다른 트랜잭션의 UNIQUE 인덱스 대기 포함)가 한도를 넘으면 PostgreSQL이 SQLSTATE 55P03을 내고, 이를
 * {@link ChatMessageLockTimeoutException}으로 바꾼다. UNIQUE 위반은 멱등 키 제약({@value #IDEMPOTENCY_CONSTRAINT})일 때만
 * {@link ChatMessageIdConflictException}이고 다른 오류는 그대로 던진다(CH-D022 (3)). 어느 경우든 트랜잭션은 롤백 대상이고 호출자는 같은
 * 트랜잭션에서 더 조회하지 않는다.
 */
@Repository
@EnableConfigurationProperties(ChatMessageProperties.class)
public class ChatMessageRepositoryAdapter implements ChatMessageRepository {

    static final String IDEMPOTENCY_CONSTRAINT = "uk_chat_messages_sender_client_message";
    private static final String LOCK_NOT_AVAILABLE = "55P03";
    private static final String UNIQUE_VIOLATION = "23505";

    private final ChatMessageJpaRepository jpa;
    private final String lockTimeout;

    public ChatMessageRepositoryAdapter(ChatMessageJpaRepository jpa, ChatMessageProperties properties) {
        this.jpa = jpa;
        this.lockTimeout = properties.lockTimeoutMillis() + "ms";
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public ChatMessage append(ChatMessage message) {
        if (message.getId() != null) {
            throw new IllegalArgumentException("이미 저장된 메시지다. messageId는 DB가 발급한다");
        }
        lockBroadcast(message.getBroadcastId());
        return translated(() -> jpa.saveAndFlush(message));
    }

    /**
     * 잠금 대기 한도를 정하고 방송 잠금을 얻는다. 같은 세션에서 다시 얻어도 막히지 않는다(트랜잭션 끝에 모두 풀린다). 그래서
     * {@link #append} 안의 재획득은 안전하다.
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockBroadcast(long broadcastId) {
        jpa.setLocalLockTimeout(lockTimeout);
        translated(() -> jpa.acquireTransactionAdvisoryLock(ChatMessageLockKey.CLASS_ID,
                ChatMessageLockKey.objectId(broadcastId)));
    }

    @Override
    public Optional<ChatMessage> findBySenderAndClientMessageId(long senderId, UUID clientMessageId) {
        return jpa.findBySenderIdAndClientMessageId(senderId, clientMessageId);
    }

    @Override
    public Optional<ChatMessage> findByDonationId(long donationId) {
        return jpa.findByDonationId(donationId);
    }

    @Override
    public Optional<ChatMessage> findById(long id) {
        return jpa.findById(id);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean markDeleted(long broadcastId, long messageId, Instant deletedAt) {
        return jpa.markDeleted(broadcastId, messageId, deletedAt) == 1;
    }

    @Override
    public List<ChatMessage> findHistory(long broadcastId, Long beforeMessageId, Instant expiryCutoff, int limit) {
        Limit max = Limit.of(limit);
        return beforeMessageId == null
                ? jpa.findLatestVisible(broadcastId, expiryCutoff, max)
                : jpa.findVisibleBefore(broadcastId, beforeMessageId, expiryCutoff, max);
    }

    @Override
    public List<ChatMessage> findHistoryAfter(long broadcastId, long afterMessageId, Instant expiryCutoff, int limit) {
        return jpa.findVisibleAfter(broadcastId, afterMessageId, expiryCutoff, Limit.of(limit));
    }

    @Override
    public Optional<Long> findFirstVisibleIdFrom(long broadcastId, Instant from, Instant expiryCutoff) {
        return jpa.findVisibleIdsFrom(broadcastId, from, expiryCutoff, Limit.of(1)).stream().findFirst();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public int deleteExpired(Instant expiryCutoff, int limit) {
        return jpa.deleteExpired(expiryCutoff, limit);
    }

    private static <T> T translated(Supplier<T> work) {
        try {
            return work.get();
        } catch (RuntimeException failure) {
            if (hasSqlState(failure, LOCK_NOT_AVAILABLE)) {
                throw new ChatMessageLockTimeoutException();
            }
            if (isIdempotencyKeyViolation(failure)) {
                throw new ChatMessageIdConflictException();
            }
            throw failure;
        }
    }

    private static boolean hasSqlState(Throwable failure, String sqlState) {
        return causes(failure).anyMatch(t -> t instanceof SQLException sql && sqlState.equals(sql.getSQLState()));
    }

    /** UNIQUE 위반(23505)이고 위반한 제약 이름이 멱등 키 제약일 때만 참이다. 이름을 알 수 없으면 거짓(그대로 던진다). */
    private static boolean isIdempotencyKeyViolation(Throwable failure) {
        if (!hasSqlState(failure, UNIQUE_VIOLATION)) {
            return false;
        }
        return causes(failure).anyMatch(t -> t instanceof ConstraintViolationException violation
                && IDEMPOTENCY_CONSTRAINT.equalsIgnoreCase(violation.getConstraintName()));
    }

    /** 원인 사슬(자기 자신부터). 자기 참조 원인에서 멈춘다. */
    private static Stream<Throwable> causes(Throwable failure) {
        return Stream.iterate(failure, t -> t != null, t -> t.getCause() == t ? null : t.getCause());
    }
}
