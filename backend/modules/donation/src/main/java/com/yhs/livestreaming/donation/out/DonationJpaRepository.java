package com.yhs.livestreaming.donation.out;

import com.yhs.livestreaming.donation.domain.Donation;
import java.time.Instant;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface DonationJpaRepository extends JpaRepository<Donation, Long> {

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(nativeQuery = true, value = """
            UPDATE donations SET canceled_at = :canceledAt WHERE order_id = :orderPk AND canceled_at IS NULL
            """)
    int markCanceled(@Param("orderPk") long orderPk, @Param("canceledAt") Instant canceledAt);
}
