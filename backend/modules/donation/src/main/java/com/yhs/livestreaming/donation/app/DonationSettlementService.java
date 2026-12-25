package com.yhs.livestreaming.donation.app;

import com.yhs.livestreaming.donation.app.api.DonationCompletedEvent;
import com.yhs.livestreaming.donation.domain.Donation;
import com.yhs.livestreaming.donation.domain.DonationOrder;
import com.yhs.livestreaming.donation.domain.DonationOrderStatus;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 결제 결과를 주문에 반영하는 공통 로직(DN-D006 (3), DN-D027). 승인 요청과 대사({@link DonationReconciliationService})가 함께 쓴다.
 *
 * <p>전이는 모두 조건부 UPDATE다. 다른 경로가 먼저 끝낸 주문은 바꾸지 않으며, 어느 메서드든 반영한 뒤의 최신 주문을 돌려준다. 호출자는 넘긴 결과가 아니라
 * 돌려받은 상태로 판단한다.
 */
@Service
public class DonationSettlementService {

    private static final Logger log = LoggerFactory.getLogger(DonationSettlementService.class);
    private static final String CURRENCY = "KRW";
    /** PG가 정한 주문번호 형식(DN-D041 (1)). 이 형식이 아닌 값은 다른 주문이라는 근거로 쓰지 않는다. */
    private static final Pattern GATEWAY_ORDER_ID = Pattern.compile("[A-Za-z0-9\\-_=]{6,64}");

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
        } else {
            complete(order, now);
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

    /**
     * 조회한 결제를 UNKNOWN·COMPLETED 주문에 반영한다(DN-D032, DN-D034, DN-D035, DN-D037). 조회하는 동안 승인 요청이 주문을 먼저 끝냈을 수 있으므로,
     * 주문 행을 잠근 뒤 그 시점의 상태로 판정한다. 근거가 부족하거나 모순되면 상태를 바꾸지 않는다. UNKNOWN 주문에 저장된
     * {@code paymentKey}가 다른 주문의 결제로 확인되면 상태는 두고 자동 조회만 멈춘다(DN-D041).
     *
     * @return 다시 조회해 볼 만한지 정하는 데 쓴다(DN-D057 (3))
     */
    @Transactional
    public LookupOutcome settleLookup(UUID orderId, GatewayPayment payment) {
        DonationOrder order = orders.findByOrderIdForUpdate(orderId).orElseThrow(() -> missing(orderId));
        boolean unknown = order.getStatus() == DonationOrderStatus.UNKNOWN;
        if (!unknown && order.getStatus() != DonationOrderStatus.COMPLETED) {
            return LookupOutcome.SETTLED;
        }
        List<String> mismatches = mismatches(order, payment);
        if (!mismatches.isEmpty()) {
            log.error("조회한 결제가 후원 주문과 다르다: orderId={}, 다른 항목={}", orderId, mismatches);
            if (unknown && belongsToAnotherOrder(order, payment) && orders.stopLookup(orderId)) {
                log.error("다른 주문의 결제로 확인돼 자동 조회를 멈춘다: orderId={}", orderId);
            }
            return LookupOutcome.SETTLED;
        }
        Instant now = now();
        if (isFullyCanceled(payment)) {
            // COMPLETED는 서버의 확정 기록이 승인 근거다. UNKNOWN은 승인된 적이 있다는 근거가 결제에 있어야 한다
            if (unknown && !wasApproved(payment)) {
                return LookupOutcome.INCONCLUSIVE;
            }
            refund(order, now);
        } else if (isPartiallyCanceled(payment)) {
            if (orders.markPartiallyCanceled(orderId, now)) {
                log.error("외부에서 부분 취소된 후원 결제를 감지했다: orderId={}, status={}", orderId, order.getStatus());
            }
        } else if (isPaidInFull(payment)) {
            if (unknown) {
                complete(order, now);
            }
        } else if (unknown && isNeverApproved(payment)) {
            orders.failUnknown(orderId, payment.status(), now);
        } else {
            return LookupOutcome.INCONCLUSIVE;
        }
        return LookupOutcome.SETTLED;
    }

    /** 주문을 확정하고 후원과 Outbox를 저장한다. 다른 경로가 먼저 끝냈거나 부분 취소가 감지된 주문이면 아무것도 하지 않는다. */
    private void complete(DonationOrder order, Instant now) {
        if (orders.complete(order.getOrderId(), LookupSchedule.nextForCompleted(now, now), now)) {
            Donation donation = donations.append(Donation.confirm(order, now));
            outbox.append(eventOf(order, donation));
        }
    }

    private void refund(DonationOrder order, Instant now) {
        if (orders.refund(order.getOrderId(), now) && order.getStatus() == DonationOrderStatus.COMPLETED) {
            donations.markCanceled(order.getId(), now);
        }
    }

    /** 나눠서 모두 취소한 결제는 잔액이 0이어도 상태가 PARTIAL_CANCELED다. 남은 금액이 없으면 취소한 방식과 관계없이 전액 취소다(DN-D037). */
    private static boolean isFullyCanceled(GatewayPayment payment) {
        return (payment.status() == GatewayPaymentStatus.CANCELED
                || payment.status() == GatewayPaymentStatus.PARTIAL_CANCELED) && hasBalance(payment, 0);
    }

    private static boolean isPartiallyCanceled(GatewayPayment payment) {
        return payment.status() == GatewayPaymentStatus.PARTIAL_CANCELED && payment.balanceAmount() != null
                && payment.balanceAmount() > 0 && payment.balanceAmount() < payment.totalAmount();
    }

    private static boolean isPaidInFull(GatewayPayment payment) {
        return payment.status() == GatewayPaymentStatus.DONE && hasBalance(payment, payment.totalAmount());
    }

    private static boolean isNeverApproved(GatewayPayment payment) {
        return payment.status() == GatewayPaymentStatus.ABORTED || payment.status() == GatewayPaymentStatus.EXPIRED;
    }

    /** 가상계좌는 입금 전 취소도 CANCELED라, 승인 즉시 결제가 끝나는 결제수단일 때만 승인된 적이 있다고 본다(DN-D036 (2)). */
    private static boolean wasApproved(GatewayPayment payment) {
        return payment.approvedAt() != null && payment.immediateMethod();
    }

    private static boolean hasBalance(GatewayPayment payment, long amount) {
        return payment.balanceAmount() != null && payment.balanceAmount() == amount;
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

    /**
     * 결제의 {@code orderId}는 바뀌지 않으므로, 저장한 {@code paymentKey}가 다른 주문의 결제면 다시 조회해도 이 주문의 결제가 될 수 없다(DN-D041).
     * 대소문자만 다르면 다른 주문이라고 단정하지 않는다. {@link #mismatches}는 반대로 정확히 같을 때만 확정을 허용한다.
     */
    private static boolean belongsToAnotherOrder(DonationOrder order, GatewayPayment payment) {
        return payment.paymentKey().equals(order.getPaymentKey()) && GATEWAY_ORDER_ID.matcher(payment.orderId()).matches()
                && !order.getOrderId().toString().equalsIgnoreCase(payment.orderId());
    }

    private static DonationCompletedEvent eventOf(DonationOrder order, Donation donation) {
        return new DonationCompletedEvent(UUID.randomUUID(), donation.getId(), order.getOrderId(),
                donation.getBroadcastId(), donation.getDonorId(), donation.getRecipientId(), donation.getAmount(),
                donation.getMessage(), donation.getCompletedAt());
    }

    private DonationOrder latest(UUID orderId) {
        return orders.findByOrderId(orderId)
                .orElseThrow(() -> missing(orderId));
    }

    private static IllegalStateException missing(UUID orderId) {
        return new IllegalStateException("결제 결과를 반영할 후원 주문이 없다: " + orderId);
    }

    /** DB(TIMESTAMPTZ) 정밀도. 자르지 않으면 저장할 때 반올림돼 이벤트에 적은 시각과 달라진다. */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
