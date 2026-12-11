package com.yhs.livestreaming.streaming.out;

import com.yhs.livestreaming.streaming.domain.StreamSession;
import com.yhs.livestreaming.streaming.domain.StreamSessionStatus;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

interface StreamSessionJpaRepository extends JpaRepository<StreamSession, UUID> {

    Optional<StreamSession> findByBroadcastIdAndStatusIn(Long broadcastId, Collection<StreamSessionStatus> statuses);

    List<StreamSession> findByBroadcastIdOrderByCreatedAtDesc(Long broadcastId);

    Optional<StreamSession> findByCredentialHash(String credentialHash);

    List<StreamSession> findByConnectionId(String connectionId);
}
