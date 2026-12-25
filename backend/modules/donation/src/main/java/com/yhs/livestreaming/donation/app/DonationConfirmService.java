package com.yhs.livestreaming.donation.app;

import com.yhs.livestreaming.donation.app.InvalidDonationOrderException.Violation;
import com.yhs.livestreaming.donation.domain.DonationOrder;
import com.yhs.livestreaming.donation.domain.DonationOrderStatus;
import com.yhs.livestreaming.global.error.BusinessException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 결제 승인(DN-W04): 선점(트랜잭션 1) → 트랜잭션 밖에서 PG 승인 → 결과 저장(트랜잭션 2, {@link DonationSettlementService}).
 *
 * <ul>
 *   <li>선점한 요청만 PG를 호출한다. 선점하지 못한 요청은 최신 주문으로 요청 값을 다시 검사하고 그 상태로 답한다(DN-D026 (4)).</li>
 *   <li>PG 응답을 기다리는 동안(최대 60초, DN-D018) DB 연결을 잡지 않도록 트랜잭션 경계를 이 유스케이스가 직접 가진다.</li>
 *   <li>선점이 커밋된 뒤 결과를 저장하지 못하면 마지막으로 확인된 APPROVING으로 답한다. 주문을 되돌리지 않고 대사가 복구한다(DN-D028).</li>
 * </ul>
 */
@Service
public class DonationConfirmService {

    private static final Logger log = LoggerFactory.getLogger(DonationConfirmService.class);

    private final DonationOrderRepository orders;
    private final DonationSettlementService settlement;
    private final PaymentGateway gateway;
    private final TransactionTemplate transaction;
    private final Clock clock;

    public DonationConfirmService(DonationOrderRepository orders, DonationSettlementService settlement,
                                  PaymentGateway gateway, PlatformTransactionManager transactions, Clock clock) {
        this.orders = orders;
        this.settlement = settlement;
        this.gateway = gateway;
        this.transaction = new TransactionTemplate(transactions);
        this.clock = clock;
    }

    /**
     * 결제를 승인하고 주문을 돌려준다. 상태는 COMPLETED(확정), APPROVING·UNKNOWN(처리 중) 가운데 하나다. APPROVING은 마지막으로 확인된 상태라 실제 DB와
     * 다를 수 있다.
     *
     * @throws InvalidDonationOrderException 입력 형식 위반(400)
     * @throws BusinessException 없거나 다른 회원의 주문(404), 금액·결제 정보 불일치·거절된 결제·승인할 수 없는 주문(409)
     * @throws IllegalTransactionStateException 이미 트랜잭션 안에서 불렀을 때
     */
    public DonationOrderView confirm(DonationConfirmCommand command) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalTransactionStateException("DonationConfirmService.confirm은 트랜잭션 밖에서 불러야 한다");
        }
        validate(command);
        Instant now = now();
        Claim claim = claim(command, now);
        if (!claim.won()) {
            return DonationOrderView.of(claim.order(), now);
        }
        PaymentApprovalResult result = gateway.approve(new PaymentApprovalCommand(command.paymentKey(),
                command.orderId().toString(), claim.order().getAmount()));
        DonationOrder settled;
        try {
            settled = settle(command, result);
        } catch (RuntimeException failure) {
            // 커밋됐는지 알 수 없으므로 주문을 다시 바꾸지 않는다. 예외 메시지에는 행의 값이 들어갈 수 있어 종류만 남긴다
            log.error("결제 승인 결과를 저장하지 못했다: orderId={}, 결과={}, 원인={}", command.orderId(),
                    result.getClass().getSimpleName(), failure.getClass().getSimpleName());
            return DonationOrderView.of(claim.order(), now);
        }
        requireConfirmedOrInProgress(settled);
        return DonationOrderView.of(settled, now);
    }

    /** @param won 이 요청이 선점했는지. 거짓이면 {@code order}가 그대로 답이다 */
    private record Claim(DonationOrder order, boolean won) {
    }

    /**
     * 선점 UPDATE는 행 잠금과 {@code paymentKey} UNIQUE 검사에서 다른 트랜잭션을 기다릴 수 있다. UPDATE의 만료 조건은 기다리기 전의
     * {@code now}로 판정하므로 그사이의 만료를 잡지 못한다. 그래서 UPDATE가 끝난 뒤 현재 시각으로 다시 검사하고, 만료됐으면 예외로 선점을
     * 롤백한다(DN-D020 (4)). 만료되지 않았으면 그 시각을 선점 시각으로 저장해, 기다린 시간이 고착 판정(DN-D031)에 들어가지 않게 한다.
     */
    private Claim claim(DonationConfirmCommand command, Instant now) {
        try {
            return transaction.execute(status -> {
                DonationOrder order = requireMatchingOrder(command);
                if (order.statusAt(now) != DonationOrderStatus.PENDING) {
                    requireConfirmedOrInProgress(order);
                    return new Claim(order, false);
                }
                boolean won = orders.claimApproval(command.orderId(), command.donorId(), command.paymentKey(), now);
                DonationOrder latest = requireMatchingOrder(command);
                requireConfirmedOrInProgress(latest);
                if (won) {
                    Instant claimedAt = now();
                    if (latest.isExpiredAt(claimedAt)) {
                        throw DonationErrorCode.ORDER_NOT_CONFIRMABLE.toException();
                    }
                    orders.markClaimedAt(command.orderId(), claimedAt);
                }
                return new Claim(latest, won);
            });
        } catch (DuplicatePaymentKeyException used) {
            throw DonationErrorCode.PAYMENT_KEY_MISMATCH.toException();
        }
    }

    /** 소유자 → 금액 → 저장된 paymentKey 순서로 검사한다(DN-D026 (2)). */
    private DonationOrder requireMatchingOrder(DonationConfirmCommand command) {
        DonationOrder order = orders.findByOrderIdAndDonor(command.orderId(), command.donorId())
                .orElseThrow(DonationErrorCode.ORDER_NOT_FOUND::toException);
        if (order.getAmount() != command.amount()) {
            throw DonationErrorCode.AMOUNT_MISMATCH.toException();
        }
        if (order.getPaymentKey() != null && !order.getPaymentKey().equals(command.paymentKey())) {
            throw DonationErrorCode.PAYMENT_KEY_MISMATCH.toException();
        }
        return order;
    }

    private static void requireConfirmedOrInProgress(DonationOrder order) {
        switch (order.getStatus()) {
            case COMPLETED, APPROVING, UNKNOWN -> {
            }
            case FAILED -> throw DonationErrorCode.PAYMENT_REJECTED.toException();
            case PENDING, CANCELED, EXPIRED, REFUNDED -> throw DonationErrorCode.ORDER_NOT_CONFIRMABLE.toException();
        }
    }

    private DonationOrder settle(DonationConfirmCommand command, PaymentApprovalResult result) {
        if (result instanceof PaymentApprovalResult.Approved approved) {
            return settlement.settleApproved(command.orderId(), approved.payment());
        }
        if (result instanceof PaymentApprovalResult.Rejected rejected) {
            return settlement.settleRejected(command.orderId(), rejected.code());
        }
        return settlement.settleUncertain(command.orderId());
    }

    /** DB(TIMESTAMPTZ) 정밀도. */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private static void validate(DonationConfirmCommand command) {
        List<Violation> violations = new ArrayList<>();
        if (command.paymentKey() == null || command.paymentKey().isEmpty()) {
            violations.add(Violation.PAYMENT_KEY_MISSING);
        } else if (!isWellFormedPaymentKey(command.paymentKey())) {
            violations.add(Violation.PAYMENT_KEY_MALFORMED);
        }
        if (command.amount() == null) {
            violations.add(Violation.AMOUNT_MISSING);
        }
        if (!violations.isEmpty()) {
            throw new InvalidDonationOrderException(violations);
        }
    }

    /** 주문에 저장할 수 있는 {@code paymentKey} 형식인지(DN-D026 (7)). */
    static boolean isWellFormedPaymentKey(String paymentKey) {
        return paymentKey.length() <= DonationOrder.PAYMENT_KEY_MAX_LENGTH
                && paymentKey.codePoints().noneMatch(DonationConfirmService::isNotAllowedInPaymentKey);
    }

    /** 공백, 제어 문자, 짝이 없는 surrogate(DN-D026 (7)). */
    private static boolean isNotAllowedInPaymentKey(int codePoint) {
        return Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint) || Character.isISOControl(codePoint)
                || Character.getType(codePoint) == Character.SURROGATE;
    }
}
