package com.yhs.livestreaming.chat.app;

import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.chat.domain.ChatMessage;
import com.yhs.livestreaming.chat.domain.InvalidMessageContentException;
import com.yhs.livestreaming.chat.domain.MessageContent;
import com.yhs.livestreaming.donation.app.api.DonationCompletedConsumer;
import com.yhs.livestreaming.donation.app.api.DonationCompletedEvent;
import com.yhs.livestreaming.donation.app.api.DonationDeliveryResult;
import com.yhs.livestreaming.member.app.api.MemberQueryApi;
import java.time.Clock;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 후원 확정 이벤트를 후원 메시지로 저장하고 커밋 뒤 전파한다(CH-D071~CH-D075). donation의 소비 포트 구현이다.
 *
 * <ul>
 *   <li>저장 트랜잭션 순서: 방송 잠금 → 후원 ID 조회 → 현재 시각 읽기 → 만료 판정 → 방송 확인 → 저장. 시각을 조회보다 먼저 읽으면 그 사이의
 *       만료 삭제를 놓쳐 지워진 메시지를 되살릴 수 있다(CH-D074 (3)).</li>
 *   <li>트랜잭션을 직접 시작하고 끝낸 뒤에 결과를 돌려준다. 호출자 트랜잭션에 참여하면 커밋 전에 성공을 돌려줄 수 있어 거부한다(DN-D043).</li>
 *   <li>커밋 뒤 전파가 실패해도 CREATED다. 다시 전달돼도 다시 전파하지 않는다(CH-D074 (4)).</li>
 *   <li>계약 위반·잠금 대기 초과·DB 오류는 예외로 알리고 여기서 다시 시도하지 않는다. 재시도는 donation의 Outbox가 한다(CH-D075).</li>
 *   <li>로그에는 이벤트·후원·방송 ID와 원인 종류만 남기고 본문과 회원 정보를 남기지 않는다(CH-D075 (4)).</li>
 * </ul>
 */
@Service
public class ChatDonationService implements DonationCompletedConsumer {

    private static final Logger log = LoggerFactory.getLogger(ChatDonationService.class);

    private final ChatMessageRepository messages;
    private final BroadcastQueryApi broadcasts;
    private final ChatMessagePropagator propagator;
    private final ChatRetentionProperties retention;
    private final TransactionTemplate transaction;
    private final Clock clock;

    public ChatDonationService(ChatMessageRepository messages, BroadcastQueryApi broadcasts, MemberQueryApi members,
                               ChatMessagePublisher publisher, ChatRetentionProperties retention,
                               PlatformTransactionManager transactions, Clock clock) {
        this.messages = messages;
        this.broadcasts = broadcasts;
        this.propagator = new ChatMessagePropagator(members, publisher, log);
        this.retention = retention;
        this.transaction = new TransactionTemplate(transactions);
        this.clock = clock;
    }

    @Override
    public DonationDeliveryResult consume(DonationCompletedEvent event) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalTransactionStateException("ChatDonationService.consume은 트랜잭션 밖에서 불러야 한다");
        }
        MessageContent content;
        try {
            content = validate(event);
        } catch (InvalidDonationEventException invalid) {
            log.error("invalid donation event, not stored: eventId={}, donationId={}, broadcastId={}, reason={}",
                    event.eventId(), event.donationId(), event.broadcastId(), invalid.reason());
            throw invalid;
        }
        Outcome outcome;
        try {
            outcome = transaction.execute(status -> save(event, content));
        } catch (RuntimeException failure) { // 예외 메시지·스택에 본문이 섞일 수 있어 종류만 남긴다
            log.warn("donation message not stored: eventId={}, donationId={}, broadcastId={}, type={}", event.eventId(),
                    event.donationId(), event.broadcastId(), failure.getClass().getName());
            throw failure;
        }
        if (outcome.saved() != null) {
            propagator.propagate(outcome.saved());
        }
        return outcome.result();
    }

    /** 계약에 맞는지 확인하고 본문을 돌려준다. 메시지 없는 후원이면 null이다. */
    private static MessageContent validate(DonationCompletedEvent event) {
        if (event.donationId() <= 0) {
            throw new InvalidDonationEventException("DONATION_ID_NOT_POSITIVE");
        }
        if (event.donorId() <= 0) {
            throw new InvalidDonationEventException("DONOR_ID_NOT_POSITIVE");
        }
        if (event.amount() <= 0) {
            throw new InvalidDonationEventException("AMOUNT_NOT_POSITIVE");
        }
        if (event.occurredAt() == null) {
            throw new InvalidDonationEventException("OCCURRED_AT_MISSING");
        }
        if (event.message() == null) {
            return null;
        }
        try {
            return MessageContent.of(event.message());
        } catch (InvalidMessageContentException invalid) {
            throw new InvalidDonationEventException("CONTENT_" + invalid.reason());
        }
    }

    /** 저장 트랜잭션 본문. */
    private Outcome save(DonationCompletedEvent event, MessageContent content) {
        messages.lockBroadcast(event.broadcastId());
        if (messages.findByDonationId(event.donationId()).isPresent()) {
            return new Outcome(DonationDeliveryResult.ALREADY_EXISTS, null);
        }
        Instant now = clock.instant();
        if (!event.occurredAt().isAfter(retention.expiryCutoff(now))) {
            return rejected(event, "EXPIRED");
        }
        if (broadcasts.findStatus(event.broadcastId()).isEmpty()) {
            return rejected(event, "BROADCAST_NOT_FOUND");
        }
        return new Outcome(DonationDeliveryResult.CREATED, messages.append(ChatMessage.donation(event.broadcastId(),
                event.donorId(), event.donationId(), event.amount(), content, now)));
    }

    private static Outcome rejected(DonationCompletedEvent event, String reason) {
        log.warn("donation message rejected: eventId={}, donationId={}, broadcastId={}, reason={}", event.eventId(),
                event.donationId(), event.broadcastId(), reason);
        return new Outcome(DonationDeliveryResult.REJECTED, null);
    }

    /** @param saved 이번에 저장한 메시지. 저장하지 않았으면 null */
    private record Outcome(DonationDeliveryResult result, ChatMessage saved) {
    }
}
