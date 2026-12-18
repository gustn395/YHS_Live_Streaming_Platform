package com.yhs.livestreaming.chat.app;

import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import com.yhs.livestreaming.chat.domain.ChatMessage;
import com.yhs.livestreaming.chat.domain.InvalidMessageContentException;
import com.yhs.livestreaming.chat.domain.MessageContent;
import com.yhs.livestreaming.chat.domain.RetryMatch;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import com.yhs.livestreaming.member.app.api.MemberQueryApi;
import com.yhs.livestreaming.member.app.api.MemberSummary;
import java.time.Clock;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 일반 메시지 전송(CH-D020~CH-D027, stomp-protocol 3.2절). 순서: 본문 정규화·검증 → 서버 과부하 판정 → 회원 단위 전송 제한 → 저장
 * 트랜잭션(방송 잠금 → 멱등 조회 → 방송 존재·LIVE 판정 → 저장) → 커밋 뒤 닉네임 조회·전파.
 *
 * <ul>
 *   <li>서버 과부하면 {@code CHAT_SEND_BUSY}로 거부하고 전송 횟수를 세지 않는다. 멱등 조회보다 먼저라 이미 저장된 메시지의 재전송도 거부된다. 이
 *       코드는 이번 시도의 거부일 뿐 그 메시지가 저장되지 않았다는 뜻이 아니다(CH-D063).</li>
 *   <li>전송 제한은 트랜잭션·저장 잠금 밖에서 한 번 부른다. 본문 규칙 위반은 세지 않고, 통과한 뒤의 실패(재전송·상태 거부·충돌·잠금 초과·
 *       롤백)에도 되돌리지 않는다(CH-D026). 조용한 성공은 제한을 통과한 뒤에만 적용된다.</li>
 *   <li>한도 초과는 {@code COMMON_TOO_MANY_REQUESTS}, 판정 불가는 {@code COMMON_RATE_LIMIT_UNAVAILABLE}이다. 판정 불가는 다시 부르지 않고
 *       회원 ID·방송 ID·실패 종류만 WARN으로 남긴다(CH-D027).</li>
 *   <li>저장 트랜잭션 경계는 이 유스케이스가 직접 가진다. 호출자 트랜잭션에 참여하면 실제 커밋 전에 전파될 수 있으므로 이미 트랜잭션 안에서
 *       부르면 거부한다(DQ3).</li>
 *   <li>LIVE 판정은 잠금을 얻은 뒤, 판정 시점에 커밋된 상태로 한다(CH-D020).</li>
 *   <li>잠금 대기 한도 초과·멱등 키 충돌은 트랜잭션이 롤백된 뒤 업무 실패로 바꾼다(CH-D021 (3)·CH-D022 (3)).</li>
 *   <li>커밋 뒤 전파 실패(닉네임 조회 실패 포함)는 저장 실패가 아니다. 방송 ID·메시지 ID만 WARN으로 남기고 본문·예외 메시지는 남기지
 *       않는다(CH-D024).</li>
 * </ul>
 */
@Service
public class ChatSendService {

    private static final Logger log = LoggerFactory.getLogger(ChatSendService.class);

    private final ChatMessageRepository messages;
    private final BroadcastQueryApi broadcasts;
    private final MemberQueryApi members;
    private final ChatMessagePublisher publisher;
    private final ChatSendRateLimiter rateLimiter;
    private final ChatSendOverloadPolicy overload;
    private final TransactionTemplate transaction;
    private final Clock clock;

    public ChatSendService(ChatMessageRepository messages, BroadcastQueryApi broadcasts, MemberQueryApi members,
                           ChatMessagePublisher publisher, ChatSendRateLimiter rateLimiter,
                           ChatSendOverloadPolicy overload, PlatformTransactionManager transactions, Clock clock) {
        this.messages = messages;
        this.broadcasts = broadcasts;
        this.members = members;
        this.publisher = publisher;
        this.rateLimiter = rateLimiter;
        this.overload = overload;
        this.transaction = new TransactionTemplate(transactions);
        this.clock = clock;
    }

    /**
     * 메시지를 저장하고 커밋 뒤 방송 Topic에 전파한다.
     *
     * @return 새로 저장했으면 {@link ChatSendResult#SENT}, 같은 메시지의 재전송이면 {@link ChatSendResult#DUPLICATE}
     * @throws ChatSendRejectedException 본문 규칙 위반, 서버 과부하, 전송 제한 초과·판정 불가, 없거나 삭제된 방송, LIVE가 아닌 방송, 멱등 키 충돌,
     *                                   잠금 대기 한도 초과
     * @throws IllegalTransactionStateException 이미 트랜잭션 안에서 불렀을 때
     */
    public ChatSendResult send(ChatSendCommand command) {
        Objects.requireNonNull(command.clientMessageId(), "clientMessageId");
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalTransactionStateException("ChatSendService.send는 트랜잭션 밖에서 불러야 한다");
        }
        MessageContent content = normalize(command.content());
        if (!overload.allows()) {
            throw new ChatSendRejectedException(ChatErrorCode.SEND_BUSY);
        }
        acquireSendQuota(command);
        Optional<ChatMessage> saved;
        try {
            saved = transaction.execute(status -> save(command, content));
        } catch (ChatMessageLockTimeoutException timeout) {
            log.warn("chat message lock timeout: broadcastId={}", command.broadcastId());
            throw new ChatSendRejectedException(ChatErrorCode.SEND_BUSY);
        } catch (ChatMessageIdConflictException conflict) {
            throw new ChatSendRejectedException(ChatErrorCode.MESSAGE_ID_CONFLICT);
        }
        if (saved.isEmpty()) {
            return ChatSendResult.DUPLICATE;
        }
        propagate(saved.get());
        return ChatSendResult.SENT;
    }

    private static MessageContent normalize(String raw) {
        try {
            return MessageContent.of(raw);
        } catch (InvalidMessageContentException invalid) {
            throw new ChatSendRejectedException(CommonErrorCode.INVALID_INPUT);
        }
    }

    private void acquireSendQuota(ChatSendCommand command) {
        boolean allowed;
        try {
            allowed = rateLimiter.tryAcquire(command.senderId());
        } catch (ChatSendRateLimitUnavailableException unavailable) {
            log.warn("chat send rate limit unavailable: memberId={}, broadcastId={}, failure={}", command.senderId(),
                    command.broadcastId(), unavailable.failureType());
            throw new ChatSendRejectedException(CommonErrorCode.RATE_LIMIT_UNAVAILABLE);
        }
        if (!allowed) {
            throw new ChatSendRejectedException(CommonErrorCode.TOO_MANY_REQUESTS);
        }
    }

    /** 저장 트랜잭션 본문. 재전송이면 비어 있다. */
    private Optional<ChatMessage> save(ChatSendCommand command, MessageContent content) {
        messages.lockBroadcast(command.broadcastId());
        Optional<ChatMessage> existing = messages.findBySenderAndClientMessageId(command.senderId(),
                command.clientMessageId());
        if (existing.isPresent()) {
            if (existing.get().matchRetry(command.broadcastId(), content) == RetryMatch.SAME) {
                return Optional.empty(); // 조용한 성공: 상태 판정·저장·전파 없음(CH-D023 (2))
            }
            throw new ChatSendRejectedException(ChatErrorCode.MESSAGE_ID_CONFLICT);
        }
        BroadcastStatusView broadcast = broadcasts.findStatus(command.broadcastId())
                .orElseThrow(() -> new ChatSendRejectedException(ChatErrorCode.BROADCAST_NOT_FOUND));
        if (broadcast.status() != BroadcastState.LIVE) {
            throw new ChatSendRejectedException(ChatErrorCode.BROADCAST_NOT_LIVE);
        }
        return Optional.of(messages.append(ChatMessage.text(command.broadcastId(), command.senderId(),
                command.clientMessageId(), content, clock.instant())));
    }

    private void propagate(ChatMessage message) {
        try {
            Optional<String> nickname = members.findById(message.getSenderId()).map(MemberSummary::nickname);
            if (nickname.isEmpty()) {
                logPropagationFailure(message);
                return;
            }
            publisher.publish(ChatHistoryItem.of(message, nickname.get()));
        } catch (RuntimeException failure) {
            logPropagationFailure(message); // 예외 메시지·스택에 본문이 섞일 수 있어 남기지 않는다
        }
    }

    private static void logPropagationFailure(ChatMessage message) {
        log.warn("chat message propagation failed after commit: broadcastId={}, messageId={}",
                message.getBroadcastId(), message.getId());
    }
}
