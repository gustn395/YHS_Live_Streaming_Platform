package com.yhs.livestreaming.donation.app;

import com.yhs.livestreaming.donation.app.api.DonationCompletedEvent;
import com.yhs.livestreaming.donation.domain.Donation;
import com.yhs.livestreaming.donation.domain.DonationOrder;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 결제 결과를 주문에 반영하는 공통 로직(DN-D006 (3), DN-D027). 승인 요청과 대사(DN-BE-04)가 함께 쓴다.
 *
 * <p>전이는 모두 조건부 UPDATE다. 다른 경로가 먼저 끝낸 주문은 바꾸지 않으며, 어느 메서드든 반영한 뒤의 최신 주문을 돌려준다. 호출자는 넘긴 결과가 아니라
 * 돌려받은 상태로 판단한다.
 */
@Service
public class DonationSettlementService {

    private static final Logger log = LoggerFactory.getLogger(DonationSettlementService.class);
    private static final String CURRENCY = "KRW";

    private final DonationOrderRepository orders;
    private final DonationRepository donations;
    private final DonationOutboxRepository outbox;
    private final Clock clock;

    public DonationSettlementService(DonationOrderRepository orders, DonationRepository donations,
                                     DonationOutboxRepository outbox, Clock clock) {
        this.orders = orders;
        this.donations = donations;
        this.outbox = outbox;
        this.clock = clock;
    }

    /**
     * 승인된 결제로 후원을 확정한다. 주문 COMPLETED·후원·Outbox를 한 트랜잭션으로 저장한다. 결제가 주문과 맞지 않으면 확정하지 않고 UNKNOWN으로 둔다.
     *
     * @throws IllegalArgumentException 승인이 끝난(DONE) 결제가 아닐 때
     */
    @Transactional
    public DonationOrder settleApproved(UUID orderId, GatewayPayment payment) {
        if (payment.status() != GatewayPaymentStatus.DONE) {
            throw new IllegalArgumentException("승인된 결제만 확정할 수 있다: " + payment.status());
        }
        DonationOrder order = latest(orderId);
        Instant now = now();
        List<String> mismatches = mismatches(order, payment);
        if (!mismatches.isEmpty()) {
            // 값은 남기지 않는다(DN-D027 (2))
            log.error("결제 승인 결과가 후원 주문과 다르다: orderId={}, 다른 항목={}", orderId, mismatches);
            orders.markApprovingUnknown(orderId, now);
        } else if (orders.complete(orderId, now)) {
            Donation donation = donations.append(Donation.confirm(order, now));
            outbox.append(eventOf(order, donation));
        }
        return latest(orderId);
    }

    /** 명확하게 거절된 결제를 반영한다. */
    @Transactional
    public DonationOrder settleRejected(UUID orderId, String code) {
        orders.failApproving(orderId, code, now());
        return latest(orderId);
    }

    /** 결제됐는지 알 수 없는 결과를 반영한다. */
    @Transactional
    public DonationOrder settleUncertain(UUID orderId) {
        orders.markApprovingUnknown(orderId, now());
        return latest(orderId);
    }

    private static List<String> mismatches(DonationOrder order, GatewayPayment payment) {
        List<String> fields = new ArrayList<>();
        if (!payment.paymentKey().equals(order.getPaymentKey())) {
            fields.add("paymentKey");
        }
        if (!order.getOrderId().toString().equals(payment.orderId())) {
            fields.add("orderId");
        }
        if (order.getAmount() != payment.totalAmount()) {
            fields.add("amount");
        }
        if (!CURRENCY.equals(payment.currency())) {
            fields.add("currency");
        }
        return fields;
    }

    private static DonationCompletedEvent eventOf(DonationOrder order, Donation donation) {
        return new DonationCompletedEvent(UUID.randomUUID(), donation.getId(), order.getOrderId(),
                donation.getBroadcastId(), donation.getDonorId(), donation.getRecipientId(), donation.getAmount(),
                donation.getMessage(), donation.getCompletedAt());
    }

    private DonationOrder latest(UUID orderId) {
        return orders.findByOrderId(orderId)
                .orElseThrow(() -> new IllegalStateException("결제 결과를 반영할 후원 주문이 없다: " + orderId));
    }

    /** DB(TIMESTAMPTZ) 정밀도. 자르지 않으면 저장할 때 반올림돼 이벤트에 적은 시각과 달라진다. */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
