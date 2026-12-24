package com.yhs.livestreaming.donation.out;

import com.yhs.livestreaming.donation.domain.Donation;
import org.springframework.data.jpa.repository.JpaRepository;

interface DonationJpaRepository extends JpaRepository<Donation, Long> {
}
