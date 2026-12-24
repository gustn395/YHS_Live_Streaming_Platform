package com.yhs.livestreaming.donation.out;

import com.yhs.livestreaming.donation.domain.DonationOrder;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface DonationOrderJpaRepository extends JpaRepository<DonationOrder, Long> {

    Optional<DonationOrder> findByDonorIdAndClientRequestId(long donorId, UUID clientRequestId);

    Optional<DonationOrder> findByOrderIdAndDonorId(UUID orderId, long donorId);

    /** 벌크 UPDATE는 1차 캐시를 고치지 않으므로 비워서, 같은 트랜잭션의 다음 조회가 바뀐 값을 읽게 한다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DonationOrder o set o.status = DonationOrderStatus.CANCELED, o.updatedAt = :now
            where o.orderId = :orderId and o.donorId = :donorId
              and o.status = DonationOrderStatus.PENDING and o.expiresAt > :now
            """)
    int cancelPending(@Param("orderId") UUID orderId, @Param("donorId") long donorId, @Param("now") Instant now);

    Optional<DonationOrder> findByOrderId(UUID orderId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DonationOrder o set o.status = DonationOrderStatus.COMPLETED, o.updatedAt = :now
            where o.orderId = :orderId and o.status in (DonationOrderStatus.APPROVING, DonationOrderStatus.UNKNOWN)
            """)
    int complete(@Param("orderId") UUID orderId, @Param("now") Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DonationOrder o set o.status = DonationOrderStatus.FAILED, o.failureCode = :failureCode,
                o.updatedAt = :now
            where o.orderId = :orderId and o.status = DonationOrderStatus.APPROVING
            """)
    int failApproving(@Param("orderId") UUID orderId, @Param("failureCode") String failureCode, @Param("now") Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DonationOrder o set o.status = DonationOrderStatus.UNKNOWN, o.updatedAt = :now
            where o.orderId = :orderId and o.status = DonationOrderStatus.APPROVING
            """)
    int markApprovingUnknown(@Param("orderId") UUID orderId, @Param("now") Instant now);
}
