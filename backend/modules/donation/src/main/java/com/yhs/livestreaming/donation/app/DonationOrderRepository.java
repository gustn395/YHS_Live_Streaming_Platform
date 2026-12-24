package com.yhs.livestreaming.donation.app;

import com.yhs.livestreaming.donation.domain.DonationOrder;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** 후원 주문 저장소 포트. 후원자가 필요한 조회는 모두 후원자 ID를 함께 받아 다른 회원의 주문을 돌려주지 않는다(DN-D024 (5)). */
public interface DonationOrderRepository {

    /**
     * 새 주문을 저장하고 저장된 값을 돌려준다. 호출자 트랜잭션 안에서 부른다.
     *
     * @throws DuplicateDonationRequestException 같은 후원자의 같은 {@code clientRequestId} 주문이 먼저 커밋됐을 때만. 트랜잭션은 롤백해야 한다.
     *                                           다른 DB 오류는 그대로 올린다(DN-D023 (4))
     */
    DonationOrder append(DonationOrder order);

    Optional<DonationOrder> findByDonorAndClientRequestId(long donorId, UUID clientRequestId);

    /** 후원자 자신의 주문. 없는 주문과 다른 회원의 주문은 똑같이 비어 있다. */
    Optional<DonationOrder> findByOrderIdAndDonor(UUID orderId, long donorId);

    /**
     * 후원자 자신의 만료 전 PENDING 주문만 CANCELED로 바꾼다(DN-D024 (4)). 호출자 트랜잭션 안에서 부른다.
     *
     * @return 이 호출이 바꿨으면 true
     */
    boolean cancelPending(UUID orderId, long donorId, Instant now);
}
