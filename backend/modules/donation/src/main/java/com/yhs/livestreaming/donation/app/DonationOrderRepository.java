package com.yhs.livestreaming.donation.app;

import com.yhs.livestreaming.donation.domain.DonationOrder;
import com.yhs.livestreaming.donation.domain.DonationOrderStatus;
import java.time.Instant;
import java.util.List;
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
     * <p>{@link #cancelPending}과 같이 호출자는 true를 받은 뒤 만료를 다시 검사하고 {@link #markClaimedAt}을 불러야 한다.
     * {@code paymentKey} UNIQUE 검사에서도 기다릴 수 있다.
     *
     * @return 이 호출이 선점했으면 true
     * @throws DuplicatePaymentKeyException 다른 주문이 이미 쓴 {@code paymentKey}일 때만. 트랜잭션은 롤백해야 한다. 다른 DB 오류는 이 예외로
     *                                      바꾸지 않는다(DN-D026 (3))
     */
    boolean claimApproval(UUID orderId, long donorId, String paymentKey, Instant now);

    /**
     * 선점에 성공한 뒤의 시각을 선점 시각({@code updated_at})으로 저장한다. {@link #claimApproval}이 받는 시각은 잠금을 기다리기 전의 것이라, 그대로 두면
     * {@link #markStuckUnknown}이 기다린 시간까지 승인 처리 시간으로 센다. 선점한 트랜잭션 안에서 부른다.
     */
    void markClaimedAt(UUID orderId, Instant claimedAt);

    /** 후원자를 확인하지 않고 주문 행을 잠가 읽는다. 조회 결과를 최신 상태로 판정할 때 쓴다. 호출자 트랜잭션 안에서 부른다. */
    Optional<DonationOrder> findByOrderIdForUpdate(UUID orderId);

    /**
     * 부분 취소가 감지되지 않은 APPROVING·UNKNOWN 주문만 COMPLETED로 바꾼다(DN-D027 (3), DN-D035 (4)). 조회 횟수는 0부터 다시 센다.
     * 호출자 트랜잭션 안에서 부른다.
     *
     * @param nextLookupAt 외부 취소를 확인할 첫 조회 시각(DN-D034 (4))
     */
    boolean complete(UUID orderId, Instant nextLookupAt, Instant now);

    /** APPROVING 주문만 FAILED로 바꾸고 PG 거절 코드를 저장한다(DN-D029). 호출자 트랜잭션 안에서 부른다. */
    boolean failApproving(UUID orderId, String failureCode, Instant now);

    /** APPROVING 주문만 UNKNOWN으로 바꾸고 최초 진입 시각을 남긴다. 바로 조회 대상이 된다(DN-D033). 호출자 트랜잭션 안에서 부른다. */
    boolean markApprovingUnknown(UUID orderId, Instant now);

    /**
     * 부분 취소가 감지되지 않은 UNKNOWN 주문만 FAILED로 바꾸고 근거가 된 결제 상태를 저장한다(DN-D032 (3)·(5)). 호출자 트랜잭션 안에서
     * 부른다.
     */
    boolean failUnknown(UUID orderId, GatewayPaymentStatus paymentStatus, Instant now);

    /** UNKNOWN·COMPLETED 주문만 REFUNDED로 바꾼다(DN-D034). 호출자 트랜잭션 안에서 부른다. */
    boolean refund(UUID orderId, Instant now);

    /** UNKNOWN·COMPLETED 주문에 부분 취소 감지 시각을 처음 한 번만 남긴다(DN-D035 (2)). 호출자 트랜잭션 안에서 부른다. */
    boolean markPartiallyCanceled(UUID orderId, Instant now);

    /** 만료된 PENDING 주문을 EXPIRED로 바꾼다. 다른 트랜잭션이 잠근 주문은 건너뛴다. 호출자 트랜잭션 안에서 부른다. */
    int expirePending(Instant now, int limit);

    /** {@code claimedBefore}까지 선점된 APPROVING 주문을 UNKNOWN으로 바꾼다. 나머지는 {@link #markApprovingUnknown}과 같다. */
    int markStuckUnknown(Instant claimedBefore, Instant now, int limit);

    /**
     * {@code unknownBefore}까지 UNKNOWN이 된 주문 가운데 아직 기록하지 않은 것을 기록했다고 표시하고 돌려준다(DN-D033 (3)). 호출자는 같은
     * 트랜잭션 안에서 로그를 남긴다(DN-D039).
     */
    List<UUID> markUnresolvedLogged(Instant unknownBefore, Instant now, int limit);

    /** 조회할 때가 된 주문을 오래된 순서로 돌려준다. */
    List<DueLookup> findDueLookups(DonationOrderStatus status, Instant now, int limit);

    /**
     * 주문이 아직 {@code status}이고 조회 일정이 남아 있을 때만 다음 조회 시각을 정하고 조회 횟수를 1 늘린다. 대상을 고른 뒤 끝난 조회를
     * 되살리지 않는다(DN-D041). 호출자 트랜잭션 안에서 부른다.
     *
     * @param nextLookupAt null이면 자동 조회를 끝낸다
     */
    boolean scheduleNextLookup(UUID orderId, DonationOrderStatus status, Instant nextLookupAt);

    /**
     * UNKNOWN 주문의 자동 조회를 멈춘다(DN-D041). 상태와 {@code paymentKey}는 그대로 둔다. 호출자 트랜잭션 안에서 부른다.
     *
     * @return 이 호출이 멈췄으면 true. 이미 멈췄거나 UNKNOWN이 아니면 false
     */
    boolean stopLookup(UUID orderId);

    /**
     * 저장된 {@code paymentKey}까지 같은 주문의 조회를 예약한다(DN-D054 (3), DN-D055). 조회가 중단되지 않은 UNKNOWN과 COMPLETED만 대상이다. 이미
     * 예약이 있으면 수신 번호만 늘린다. 주문 상태와 정기 조회 일정은 바꾸지 않는다. 호출자 트랜잭션 안에서 부른다.
     *
     * @param completedToo false면 COMPLETED 주문은 예약하지 않는다
     */
    void requestLookup(UUID orderId, String paymentKey, boolean completedToo, Instant now);

    /** 지금 조회할 수 있는 예약을 가능 시각이 이른 순서로 돌려준다. 조회하지 않는 상태가 된 주문은 뺀다. */
    List<DueLookup> findRequestedLookups(Instant now, int limit);

    /**
     * 예약이 있으면 다음 예약 조회 가능 시각을 정한다. 예약은 끝내지 않는다(DN-D055 (5)). 호출자 트랜잭션 안에서 부른다.
     *
     * @param allowedBy 가능 시각이 이 시각까지인 예약만 시작한다. null이면 가능 시각을 보지 않는다
     * @return 지금 수신 번호. 시작할 예약이 없으면 비어 있다
     */
    Optional<Long> startRequestedLookup(UUID orderId, Instant allowedBy, Instant nextAllowedAt);

    /** 주문 행을 잠그고 예약을 읽는다. 예약이 없으면 비어 있다. 호출자 트랜잭션 안에서 부른다. */
    Optional<LookupRequest> findLookupRequestForUpdate(UUID orderId);

    /** 예약을 끝내거나(null) 새 첫 수신 시각으로 바꾼다. 조회 가능 시각은 그대로 둔다. 호출자 트랜잭션 안에서 부른다. */
    void replaceLookupRequest(UUID orderId, Instant firstReceivedAt);
}
