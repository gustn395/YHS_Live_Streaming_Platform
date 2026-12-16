package com.yhs.livestreaming.chat.app;

import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import com.yhs.livestreaming.chat.domain.ChatMessage;
import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 메시지 논리 삭제(CH-D034~CH-D039). 순서: 방송 존재 → 메시지 존재(방송 일치·만료 포함) → 권한 → 조건부 삭제 → 커밋 → 알림.
 *
 * <ul>
 *   <li>동시 삭제는 저장소의 조건부 갱신이 하나만 통과시킨다. 바꾼 것이 없는 요청도 성공이고 알리지 않는다(CH-D034).
 *       검증을 통과한 뒤 만료 삭제가 그 행을 먼저 지운 경우도 같다(CH-D053).</li>
 *   <li>방송 존재를 확인한 뒤 방송 삭제가 커밋돼도 메시지 삭제를 진행한다(CH-D035 (5)). 방송별 저장 잠금은 쓰지 않는다.</li>
 *   <li>트랜잭션 경계는 이 유스케이스가 직접 가진다. 호출자 트랜잭션에 참여하면 커밋 전에 알림이 나갈 수 있어 거부한다.</li>
 *   <li>커밋 뒤 알림 실패는 삭제 실패가 아니다. 방송 ID·메시지 ID만 WARN으로 남기고 재시도하지 않는다(CH-D037). 삭제한 사람은
 *       남기지 않는다(CH-D039).</li>
 * </ul>
 */
@Service
public class ChatDeleteService {

    private static final Logger log = LoggerFactory.getLogger(ChatDeleteService.class);

    private final ChatMessageRepository messages;
    private final BroadcastQueryApi broadcasts;
    private final ChatDeletionPublisher publisher;
    private final ChatRetentionProperties retention;
    private final TransactionTemplate transaction;
    private final Clock clock;

    public ChatDeleteService(ChatMessageRepository messages, BroadcastQueryApi broadcasts,
                             ChatDeletionPublisher publisher, ChatRetentionProperties retention,
                             PlatformTransactionManager transactions, Clock clock) {
        this.messages = messages;
        this.broadcasts = broadcasts;
        this.publisher = publisher;
        this.retention = retention;
        this.transaction = new TransactionTemplate(transactions);
        this.clock = clock;
    }

    /**
     * 메시지를 지우고, 이 요청이 실제로 지웠으면 커밋 뒤 한 번 알린다. 이미 지워진 메시지면 아무것도 바꾸지 않고 끝난다.
     *
     * @throws BusinessException 없거나 삭제된 방송, 없거나 다른 방송이거나 만료된 메시지면 404, 작성자도 방송 소유자도 아니면 403
     * @throws IllegalTransactionStateException 이미 트랜잭션 안에서 불렀을 때
     */
    public void delete(long broadcastId, long messageId, long memberId) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalTransactionStateException("ChatDeleteService.delete는 트랜잭션 밖에서 불러야 한다");
        }
        Instant now = clock.instant();
        boolean deleted = Boolean.TRUE.equals(
                transaction.execute(status -> deleteIfAllowed(broadcastId, messageId, memberId, now)));
        if (deleted) {
            propagate(broadcastId, messageId);
        }
    }

    private boolean deleteIfAllowed(long broadcastId, long messageId, long memberId, Instant now) {
        BroadcastStatusView broadcast = broadcasts.findStatus(broadcastId)
                .orElseThrow(() -> notFound(ChatErrorCode.BROADCAST_NOT_FOUND));
        Instant expiryCutoff = retention.expiryCutoff(now);
        ChatMessage message = messages.findById(messageId)
                .filter(found -> found.getBroadcastId() == broadcastId && found.getCreatedAt().isAfter(expiryCutoff))
                .orElseThrow(() -> notFound(ChatErrorCode.MESSAGE_NOT_FOUND));
        if (!message.canBeDeletedBy(memberId, broadcast.ownerId())) {
            throw new BusinessException(CommonErrorCode.ACCESS_DENIED, "메시지를 삭제할 권한이 없습니다.");
        }
        return messages.markDeleted(broadcastId, messageId, now.truncatedTo(ChronoUnit.MICROS));
    }

    private static BusinessException notFound(ChatErrorCode error) {
        return new BusinessException(error, error.detail());
    }

    private void propagate(long broadcastId, long messageId) {
        try {
            publisher.publishMessageDeleted(broadcastId, messageId);
        } catch (RuntimeException failure) { // 예외 메시지에 내부 정보가 섞일 수 있어 남기지 않는다
            log.warn("chat message deletion notice failed after commit: broadcastId={}, messageId={}", broadcastId,
                    messageId);
        }
    }
}
