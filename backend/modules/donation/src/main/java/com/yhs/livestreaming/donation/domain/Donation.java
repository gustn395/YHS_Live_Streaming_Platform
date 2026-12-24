package com.yhs.livestreaming.donation.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * 확정 후원(DN-D003 (2)). 주문당 최대 1건이다. 방송·후원자·수신자·금액·메시지는 주문 값을 그대로 옮긴다. 스키마는 Flyway
 * {@code V20261224_2__donation_create_donations_and_outbox.sql}이 원본이다.
 */
@Entity
@Table(name = "donations")
public class Donation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 주문의 내부 PK({@code donation_orders.id}). 외부 {@code orderId}가 아니다. */
    @Column(name = "order_id", nullable = false, updatable = false)
    private Long orderPk;

    @Column(name = "broadcast_id", nullable = false, updatable = false)
    private Long broadcastId;

    @Column(name = "donor_id", nullable = false, updatable = false)
    private Long donorId;

    @Column(name = "recipient_id", nullable = false, updatable = false)
    private Long recipientId;

    @Column(name = "amount", nullable = false, updatable = false)
    private long amount;

    @Column(name = "message", length = DonationMessage.MAX_CODE_POINTS, updatable = false)
    private String message;

    /** 서비스가 후원을 확정한 시각. PG 승인 시각이 아니다(DN-D030 (2)). */
    @Column(name = "completed_at", nullable = false, updatable = false)
    private Instant completedAt;

    protected Donation() {
    }

    /** 확정 시각은 DB(TIMESTAMPTZ) 정밀도로 자른다. */
    public static Donation confirm(DonationOrder order, Instant confirmedAt) {
        Donation donation = new Donation();
        donation.orderPk = order.getId();
        donation.broadcastId = order.getBroadcastId();
        donation.donorId = order.getDonorId();
        donation.recipientId = order.getRecipientId();
        donation.amount = order.getAmount();
        donation.message = order.getMessage();
        donation.completedAt = confirmedAt.truncatedTo(ChronoUnit.MICROS);
        return donation;
    }

    public Long getId() {
        return id;
    }

    public Long getOrderPk() {
        return orderPk;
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

    public Instant getCompletedAt() {
        return completedAt;
    }
}
