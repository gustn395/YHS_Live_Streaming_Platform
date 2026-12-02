package com.yhs.livestreaming.broadcast.out;

import com.yhs.livestreaming.broadcast.domain.Broadcast;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

interface BroadcastJpaRepository extends JpaRepository<Broadcast, Long> {

    Optional<Broadcast> findByIdAndDeletedAtIsNull(Long id);

    Page<Broadcast> findByOwnerIdAndDeletedAtIsNull(Long ownerId, Pageable pageable);
}
