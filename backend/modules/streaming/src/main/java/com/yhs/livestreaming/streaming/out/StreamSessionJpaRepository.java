package com.yhs.livestreaming.streaming.out;

import com.yhs.livestreaming.streaming.domain.StreamSession;
import com.yhs.livestreaming.streaming.domain.StreamSessionStatus;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.transaction.annotation.Transactional;

/**
 * 직접 선언한 조회에는 Spring Data가 트랜잭션을 걸지 않는다. {@code NEVER}처럼 동기화만 켜진 범위에서 부르면 연결이 그 범위가 끝날 때까지 묶이므로,
 * 조회마다 읽기 전용 트랜잭션을 걸어 끝나면 반환한다(ST-D059). 이미 열린 트랜잭션에는 참여한다.
 */
interface StreamSessionJpaRepository extends JpaRepository<StreamSession, UUID> {

    @Transactional(readOnly = true)
    Optional<StreamSession> findByBroadcastIdAndStatusIn(Long broadcastId, Collection<StreamSessionStatus> statuses);

    @Transactional(readOnly = true)
    List<StreamSession> findByBroadcastIdOrderByCreatedAtDesc(Long broadcastId);

    @Transactional(readOnly = true)
    Optional<StreamSession> findByCredentialHash(String credentialHash);

    @Transactional(readOnly = true)
    List<StreamSession> findByConnectionId(String connectionId);

    @Transactional(readOnly = true)
    List<StreamSession> findByStatusInAndIdGreaterThanOrderById(Collection<StreamSessionStatus> statuses, UUID after,
                                                                Limit limit);

    @Transactional(readOnly = true)
    List<StreamSession> findByStatusAndCredentialExpiresAtLessThanEqualAndIdGreaterThanOrderById(
            StreamSessionStatus status, Instant now, UUID after, Limit limit);
}
