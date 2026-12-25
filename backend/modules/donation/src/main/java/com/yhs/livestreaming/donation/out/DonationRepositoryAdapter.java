package com.yhs.livestreaming.donation.out;

import com.yhs.livestreaming.donation.app.DonationRepository;
import com.yhs.livestreaming.donation.domain.Donation;
import java.time.Instant;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** {@link DonationRepository}의 JPA 구현. */
@Repository
public class DonationRepositoryAdapter implements DonationRepository {

    private final DonationJpaRepository jpa;

    DonationRepositoryAdapter(DonationJpaRepository jpa) {
        this.jpa = jpa;
    }

    /** 뒤이어 JDBC로 저장하는 Outbox 행이 이 행을 참조하므로 바로 flush한다. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Donation append(Donation donation) {
        return jpa.saveAndFlush(donation);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void markCanceled(long orderPk, Instant canceledAt) {
        jpa.markCanceled(orderPk, canceledAt);
    }
}
