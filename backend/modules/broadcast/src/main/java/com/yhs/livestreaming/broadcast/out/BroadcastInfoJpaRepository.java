package com.yhs.livestreaming.broadcast.out;

import com.yhs.livestreaming.broadcast.domain.Broadcast;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** 방송 정보 조회(BC-D080). 읽기만 하므로 CRUD 메서드가 없는 {@link Repository}를 쓴다. */
interface BroadcastInfoJpaRepository extends Repository<Broadcast, Long> {

    /** (id, 제목, 시작 시각, 종료 시각). 논리 삭제 제외(BC-D081). */
    @Query("select b.id, b.title, b.startedAt, b.endedAt from Broadcast b where b.id in :ids and b.deletedAt is null")
    List<Object[]> findOverviews(@Param("ids") Collection<Long> ids);

    /**
     * (id, 소유자, 송출 경로 식별자, 시작 시각, 종료 시각). (시작 시각, id)가 커서보다 뒤이고 시작 시각이 상한 미만인 것(keyset, BC-D082).
     * {@code startedAt >= :after}를 따로 두어 인덱스가 시작 위치로 쓸 수 있게 한다. 시작 전 방송은 startedAt이 null이라 빠진다.
     */
    @Query("select b.id, b.ownerId, b.streamPathId, b.startedAt, b.endedAt from Broadcast b"
            + " where b.deletedAt is null and b.startedAt >= :after and b.startedAt < :before"
            + " and (b.startedAt > :after or b.id > :afterId) order by b.startedAt, b.id")
    List<Object[]> findStarted(@Param("after") Instant after, @Param("afterId") long afterId,
                               @Param("before") Instant before, Limit limit);
}
