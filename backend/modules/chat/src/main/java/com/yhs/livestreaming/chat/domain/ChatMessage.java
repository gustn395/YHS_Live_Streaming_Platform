package com.yhs.livestreaming.chat.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * 채팅 메시지(docs/chat/CONTEXT.md). 스키마는 Flyway 마이그레이션의 {@code chat_messages}가 원본이다.
 *
 * <ul>
 *   <li>방송·작성자는 다른 모듈 데이터의 ID 참조이고 Entity 연관을 두지 않는다(module.md 5장).</li>
 *   <li>닉네임은 저장하지 않는다. 표시할 때 member 공개 계약으로 조회한다(CH-D009).</li>
 *   <li>messageId는 DB가 발급하고(GENERATED ALWAYS IDENTITY) 이 클래스는 ID를 정하지 않는다. 저장 순서 보장은 저장소가 한다(CH-D008).</li>
 *   <li>생성 시각은 호출자가 global Clock에서 받아 넘기고 DB 정밀도(마이크로초)로 자른다. 이 클래스는 Clock에 의존하지 않는다.</li>
 *   <li>논리 삭제된 메시지의 본문은 {@link #visibleContent()}로 내보내지 않는다(CH-D007 (3)). 삭제는 저장소의 조건부 갱신이 한다(CH-D034).</li>
 * </ul>
 */
@Entity
@Table(name = "chat_messages")
public class ChatMessage {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false, updatable = false)
    private Long id;

    /** broadcast 방송 ID. 논리 참조라 FK·연관을 두지 않는다. */
    @Column(name = "broadcast_id", nullable = false, updatable = false)
    private Long broadcastId;

    /** 작성자 회원 ID. 후원 메시지는 후원자다(CH-D071). 논리 참조다. */
    @Column(name = "sender_id", nullable = false, updatable = false)
    private Long senderId;

    /** 클라이언트가 전송마다 만드는 멱등 키. UNIQUE(sender_id, client_message_id)(CH-D007). 후원 메시지는 null이다(CH-D071). */
    @Column(name = "client_message_id", updatable = false)
    private UUID clientMessageId;

    @Enumerated(EnumType.STRING)
    @Column(name = "message_type", length = 20, nullable = false, updatable = false)
    private MessageType messageType;

    /** 정규화한 본문(CH-D006). 논리 삭제 뒤에도 만료 삭제 전까지 행에 남지만 밖으로 내보내지 않는다. 메시지 없는 후원만 null이다. */
    @Column(name = "content", length = MessageContent.MAX_CODE_POINTS, updatable = false)
    private String content;

    /** 후원 ID. 후원 메시지의 멱등 키(UNIQUE)이고 TEXT는 null이다(CH-D071·CH-D074). donation 후원의 논리 참조다. */
    @Column(name = "donation_id", updatable = false)
    private Long donationId;

    /** 표시용 후원 금액(원). 원본은 donation이고 TEXT는 null이다(CH-D071). */
    @Column(name = "donation_amount", updatable = false)
    private Long donationAmount;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    protected ChatMessage() {
    }

    /**
     * 일반 메시지를 만든다. 저장은 저장소의 {@code append}로 한다.
     *
     * @param createdAt 호출자가 Clock에서 받은 생성 시각
     */
    public static ChatMessage text(long broadcastId, long senderId, UUID clientMessageId, MessageContent content,
                                   Instant createdAt) {
        Objects.requireNonNull(clientMessageId, "clientMessageId");
        Objects.requireNonNull(content, "content");
        Objects.requireNonNull(createdAt, "createdAt");
        ChatMessage message = new ChatMessage();
        message.broadcastId = broadcastId;
        message.senderId = senderId;
        message.clientMessageId = clientMessageId;
        message.messageType = MessageType.TEXT;
        message.content = content.value();
        message.createdAt = createdAt.truncatedTo(ChronoUnit.MICROS);
        return message;
    }

    /**
     * 후원 메시지를 만든다(CH-D071). 작성자는 후원자다.
     *
     * @param content   메시지 없는 후원이면 null
     * @param createdAt 호출자가 Clock에서 받은 생성 시각
     */
    public static ChatMessage donation(long broadcastId, long donorId, long donationId, long amount,
                                       MessageContent content, Instant createdAt) {
        Objects.requireNonNull(createdAt, "createdAt");
        ChatMessage message = new ChatMessage();
        message.broadcastId = broadcastId;
        message.senderId = donorId;
        message.messageType = MessageType.DONATION;
        message.content = content == null ? null : content.value();
        message.donationId = donationId;
        message.donationAmount = amount;
        message.createdAt = createdAt.truncatedTo(ChronoUnit.MICROS);
        return message;
    }

    /**
     * 같은 회원·clientMessageId로 다시 온 전송과 비교한다(CH-D007). 방송과 정규화한 본문이 모두 같아야 {@link RetryMatch#SAME}이다.
     * 논리 삭제된 메시지도 같은 기준으로 판정하며, 판정 결과는 본문을 드러내지 않는다.
     */
    public RetryMatch matchRetry(long broadcastId, MessageContent content) {
        boolean same = this.broadcastId == broadcastId && this.content.equals(content.value());
        return same ? RetryMatch.SAME : RetryMatch.CONFLICT;
    }

    /**
     * 이 회원이 지울 수 있는지 판정한다(CH-D035 (4)). TEXT와 후원 메시지(CH-D076)는 작성자와 그 방송 소유자만 지울 수 있다. 다른
     * 유형은 이 규칙을 물려받지 않으므로(CH-D036) {@code default}를 두지 않는다. 유형을 더하면 규칙을 정할 때까지 컴파일되지 않는다.
     */
    public boolean canBeDeletedBy(long memberId, long broadcastOwnerId) {
        return switch (messageType) {
            case TEXT, DONATION -> memberId == senderId || memberId == broadcastOwnerId;
        };
    }

    /** 밖으로 내보낼 수 있는 본문. 논리 삭제됐거나 메시지 없는 후원이면 비어 있다. 둘은 {@link #isDeleted()}로 구분한다. */
    public Optional<String> visibleContent() {
        return isDeleted() ? Optional.empty() : Optional.ofNullable(content);
    }

    public boolean isDeleted() {
        return deletedAt != null;
    }

    public Long getId() {
        return id;
    }

    public long getBroadcastId() {
        return broadcastId;
    }

    public long getSenderId() {
        return senderId;
    }

    public UUID getClientMessageId() {
        return clientMessageId;
    }

    public Long getDonationId() {
        return donationId;
    }

    public Long getDonationAmount() {
        return donationAmount;
    }

    public MessageType getMessageType() {
        return messageType;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getDeletedAt() {
        return deletedAt;
    }
}
