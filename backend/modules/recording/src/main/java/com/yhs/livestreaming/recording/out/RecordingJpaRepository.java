package com.yhs.livestreaming.recording.out;

import com.yhs.livestreaming.recording.domain.Recording;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface RecordingJpaRepository extends JpaRepository<Recording, Long> {

    Optional<Recording> findByBroadcastId(long broadcastId);

    Optional<Recording> findByStreamPathId(String streamPathId);

    @Query("select r.broadcastId from Recording r where r.broadcastId in :broadcastIds")
    Set<Long> findRecordedBroadcastIds(@Param("broadcastIds") Collection<Long> broadcastIds);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Recording r where r.broadcastId = :broadcastId")
    Optional<Recording> findByBroadcastIdForUpdate(@Param("broadcastId") long broadcastId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Recording r where r.id = :id")
    Optional<Recording> findByIdForUpdate(@Param("id") long id);

    /** 조건은 부분 인덱스 ix_recordings_open과 같다. */
    @Query("""
            select r from Recording r
            where r.ingestFinishedAt is null or (r.stopRequestedAt is not null and r.stopConfigRemovedAt is null)
            order by r.id""")
    List<Recording> findOpen();

    /** 동시에 넣어도 하나만 남는다. 진 쪽은 이긴 쪽의 커밋을 기다린 뒤 아무것도 하지 않는다. */
    @Modifying
    @Query(nativeQuery = true, value = """
            INSERT INTO recordings (broadcast_id, owner_id, stream_path_id, status, admitted, stop_reason,
                stop_requested_at, stop_requested_duration_ms, stop_requested_bytes, boundary_state, boundary_order,
                created_at, updated_at)
            VALUES (:#{#r.broadcastId}, :#{#r.ownerId}, :#{#r.streamPathId}, :#{#r.status.name()}, :#{#r.admitted},
                :#{#r.stopReason?.name()}, CAST(:#{#r.stopRequestedAt} AS timestamptz),
                CAST(:#{#r.stopRequestedDurationMs} AS bigint), CAST(:#{#r.stopRequestedBytes} AS bigint),
                :#{#r.boundaryState.name()}, CAST(:#{#r.boundaryOrder} AS bigint), :now, :now)
            ON CONFLICT (broadcast_id) DO NOTHING""")
    void insertIfAbsent(@Param("r") Recording recording, @Param("now") Instant now);
}
