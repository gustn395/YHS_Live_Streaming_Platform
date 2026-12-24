package com.yhs.livestreaming.donation.app;

import com.yhs.livestreaming.donation.domain.DonationOrder;
import com.yhs.livestreaming.donation.domain.DonationOrderStatus;
import com.yhs.livestreaming.global.error.BusinessException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 후원자 자신의 주문 조회와 결제 포기(DN-D024). 없는 주문과 다른 회원의 주문은 똑같이 404다. 만료된 PENDING은 EXPIRED로 보이고, 이때 DB는
 * 바꾸지 않는다(DN-D020 (3)).
 */
@Service
public class DonationOrderService {

    private final DonationOrderRepository orders;
    private final Clock clock;

    public DonationOrderService(DonationOrderRepository orders, Clock clock) {
        this.orders = orders;
        this.clock = clock;
    }

    /** @throws BusinessException 없거나 다른 회원의 주문(404) */
    @Transactional(readOnly = true)
    public DonationOrderView get(UUID orderId, long donorId) {
        return DonationOrderView.of(ownOrder(orderId, donorId), now());
    }

    /**
     * 만료 전 PENDING 주문을 CANCELED로 바꾼다. 이미 CANCELED면 만료와 관계없이 그대로 돌려준다.
     *
     * <p>조건부 UPDATE로 먼저 바꾸고, 바꾸지 못한 이유는 소유자를 확인하는 조회로 판정한다. 승인 선점과 겹쳐도 하나만 전이한다. UPDATE가 잠금을
     * 기다리는 동안 만료될 수 있어, 바꾼 뒤 현재 시각으로 다시 검사하고 만료됐으면 예외로 롤백한다(DN-D020 (3)).
     *
     * @throws BusinessException 없거나 다른 회원의 주문(404), 만료됐거나 다른 상태인 주문(409)
     */
    @Transactional
    public DonationOrderView cancel(UUID orderId, long donorId) {
        Instant now = now();
        boolean canceled = orders.cancelPending(orderId, donorId, now);
        DonationOrder order = ownOrder(orderId, donorId);
        if (canceled ? order.isExpiredAt(now()) : order.getStatus() != DonationOrderStatus.CANCELED) {
            throw DonationErrorCode.ORDER_NOT_CANCELABLE.toException();
        }
        return DonationOrderView.of(order, now);
    }

    private DonationOrder ownOrder(UUID orderId, long donorId) {
        return orders.findByOrderIdAndDonor(orderId, donorId)
                .orElseThrow(DonationErrorCode.ORDER_NOT_FOUND::toException);
    }

    /** DB(TIMESTAMPTZ) 정밀도로 잘라 SQL의 만료 비교와 도메인의 만료 비교가 같은 값을 쓰게 한다. */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
