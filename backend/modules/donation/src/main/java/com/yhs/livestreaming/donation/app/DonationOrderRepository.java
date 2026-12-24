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
     * <p>잠금을 기다리는 동안 {@code now}가 지난 값이 될 수 있다. 호출자는 true를 받은 뒤 현재 시각으로 만료를 다시 검사하고, 만료됐으면
     * 롤백해야 한다.
     *
     * @return 이 호출이 바꿨으면 true
     */
    boolean cancelPending(UUID orderId, long donorId, Instant now);

    /** 후원자를 확인하지 않는 조회. 이미 선점한 주문의 결과를 저장할 때만 쓴다. */
    Optional<DonationOrder> findByOrderId(UUID orderId);

    /**
     * 후원자 자신의 만료 전 PENDING 주문을 APPROVING으로 바꾸고 {@code paymentKey}를 저장한다(DN-D006 (1)). 호출자 트랜잭션 안에서 부른다.
     *
     * <p>{@link #cancelPending}과 같이 호출자는 true를 받은 뒤 만료를 다시 검사해야 한다. {@code paymentKey} UNIQUE 검사에서도 기다릴 수 있다.
     *
     * @return 이 호출이 선점했으면 true
     * @throws DuplicatePaymentKeyException 다른 주문이 이미 쓴 {@code paymentKey}일 때만. 트랜잭션은 롤백해야 한다. 다른 DB 오류는 이 예외로
     *                                      바꾸지 않는다(DN-D026 (3))
     */
    boolean claimApproval(UUID orderId, long donorId, String paymentKey, Instant now);

    /** APPROVING·UNKNOWN 주문만 COMPLETED로 바꾼다(DN-D027 (3)). 호출자 트랜잭션 안에서 부른다. */
    boolean complete(UUID orderId, Instant now);

    /** APPROVING 주문만 FAILED로 바꾸고 PG 거절 코드를 저장한다(DN-D029). 호출자 트랜잭션 안에서 부른다. */
    boolean failApproving(UUID orderId, String failureCode, Instant now);

    /** APPROVING 주문만 UNKNOWN으로 바꾼다. 호출자 트랜잭션 안에서 부른다. */
    boolean markApprovingUnknown(UUID orderId, Instant now);
}
