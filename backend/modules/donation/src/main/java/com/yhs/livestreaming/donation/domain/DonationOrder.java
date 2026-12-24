package com.yhs.livestreaming.donation.domain;

import com.yhs.livestreaming.global.persistence.BaseTimeEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

/**
 * 후원 주문(DN-D003·DN-D005). 스키마는 Flyway {@code V20261224_1__donation_create_donation_orders.sql}이 원본이고 Hibernate는 검증만
 * 한다. 상태는 이 객체를 고쳐 바꾸지 않고 저장소의 조건부 UPDATE로만 바꾼다(겹친 요청 중 하나만 전이하도록).
 */
@Entity
@Table(name = "donation_orders")
public class DonationOrder extends BaseTimeEntity {

    /** PG가 주는 {@code paymentKey}의 최대 길이. */
    public static final int PAYMENT_KEY_MAX_LENGTH = 200;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 외부 식별자. REST 경로와 Toss orderId에 쓴다. */
    @Column(name = "order_id", nullable = false, updatable = false)
    private UUID orderId;

    /** 화면이 후원 시도마다 만드는 멱등 키. 후원자 안에서만 유일하다(DN-D023). */
    @Column(name = "client_request_id", nullable = false, updatable = false)
    private UUID clientRequestId;

    @Column(name = "broadcast_id", nullable = false, updatable = false)
    private Long broadcastId;

    @Column(name = "donor_id", nullable = false, updatable = false)
    private Long donorId;

    /** 주문 생성 때의 방송 소유자. 서버가 정한다(DN-D004 (3)). */
    @Column(name = "recipient_id", nullable = false, updatable = false)
    private Long recipientId;

    @Column(name = "amount", nullable = false, updatable = false)
    private long amount;

    @Column(name = "message", length = DonationMessage.MAX_CODE_POINTS, updatable = false)
    private String message;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 20, nullable = false)
    private DonationOrderStatus status;

    /** 승인 선점 때 저장한다(DN-D006 (1)). 이 객체로 쓰지 않고 저장소의 조건부 UPDATE만 쓴다. */
    @Column(name = "payment_key", length = PAYMENT_KEY_MAX_LENGTH, insertable = false, updatable = false)
    private String paymentKey;

    /** PG가 명확하게 거절한 오류 코드. 저장소의 조건부 UPDATE로만 쓰고 응답에 넣지 않는다(DN-D029). */
    @Column(name = "failure_code", length = 100, insertable = false)
    private String failureCode;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    protected DonationOrder() {
    }

    /** 새 주문. 만료 시각은 지금 정해 저장하므로 나중에 설정을 바꿔도 이 주문에는 영향이 없다(DN-D020 (1)). */
    public static DonationOrder place(UUID orderId, UUID clientRequestId, long broadcastId, long donorId, long recipientId,
                                      DonationAmount amount, DonationMessage message, Instant now, Duration ttl) {
        if (donorId == recipientId) {
            throw new IllegalArgumentException("donor must not be the recipient");
        }
        DonationOrder order = new DonationOrder();
        order.orderId = Objects.requireNonNull(orderId, "orderId");
        order.clientRequestId = Objects.requireNonNull(clientRequestId, "clientRequestId");
        order.broadcastId = broadcastId;
        order.donorId = donorId;
        order.recipientId = recipientId;
        order.amount = amount.won();
        order.message = message.value();
        order.status = DonationOrderStatus.PENDING;
        order.expiresAt = now.plus(ttl).truncatedTo(ChronoUnit.MICROS); // DB(TIMESTAMPTZ) 정밀도
        return order;
    }

    /** 그 시각에 유효한 상태. 만료 시각과 같거나 지난 PENDING은 DB 값이 그대로여도 EXPIRED다(DN-D020 (2)·(3)). */
    public DonationOrderStatus statusAt(Instant now) {
        return status == DonationOrderStatus.PENDING && isExpiredAt(now) ? DonationOrderStatus.EXPIRED : status;
    }

    /** 상태와 관계없이 만료 시각과 같거나 지났는지(DN-D020 (2)). */
    public boolean isExpiredAt(Instant now) {
        return !now.isBefore(expiresAt);
    }

    /** 같은 멱등 키로 다시 온 요청이 처음 요청과 같은 내용인지(DN-D023 (2)). */
    public boolean isSameRequest(long broadcastId, DonationAmount amount, DonationMessage message) {
        return this.broadcastId == broadcastId && this.amount == amount.won()
                && Objects.equals(this.message, message.value());
    }

    /** 내부 PK. 외부에 내보내지 않는다. */
    public Long getId() {
        return id;
    }

    public UUID getOrderId() {
        return orderId;
    }

    public UUID getClientRequestId() {
        return clientRequestId;
    }

    public Long getBroadcastId() {
        return broadcastId;
    }

    public Long getDonorId() {
        return donorId;
    }

    public Long getRecipientId() {
        return recipientId;
    }

    public long getAmount() {
        return amount;
    }

    public String getMessage() {
        return message;
    }

    /** 저장된 상태. 응답과 판정에는 만료를 반영한 {@link #statusAt}을 쓴다. */
    public DonationOrderStatus getStatus() {
        return status;
    }

    /** 선점 전이면 null이다. 응답과 로그에 넣지 않는다. */
    public String getPaymentKey() {
        return paymentKey;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }
}
