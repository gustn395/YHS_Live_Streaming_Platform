package com.yhs.livestreaming.broadcast.out;

import com.yhs.livestreaming.broadcast.domain.Broadcast;
import org.springframework.data.jpa.repository.JpaRepository;

interface BroadcastJpaRepository extends JpaRepository<Broadcast, Long> {
}
