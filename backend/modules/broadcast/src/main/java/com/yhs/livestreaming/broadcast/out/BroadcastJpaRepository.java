package com.yhs.livestreaming.broadcast.out;

import com.yhs.livestreaming.broadcast.domain.Broadcast;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface BroadcastJpaRepository extends JpaRepository<Broadcast, Long> {

    String STATUS = "com.yhs.livestreaming.broadcast.domain.BroadcastStatus";

    /** 공개 목록 조건(BC-D031): 논리 삭제되지 않은 LIVE·INTERRUPTED. */
    String PUBLIC_WHERE = " where b.status in (" + STATUS + ".LIVE, " + STATUS + ".INTERRUPTED) and b.deletedAt is null";

    /** 자동 종료 대상 조건(BC-D062): 논리 삭제되지 않은 INTERRUPTED이고 마감이 지났다. 상태 리터럴은 마감 부분 인덱스 조건과 맞춘다. */
    String EXPIRED_WHERE = " where b.status = " + STATUS + ".INTERRUPTED and b.deletedAt is null"
            + " and b.reconnectDeadlineAt <= :now";

    /** 자동 종료 대상 정렬(BC-D066 (3)): 마감 오름차순, 같으면 id 오름차순. keyset 조건과 같은 순서다. */
    String EXPIRED_ORDER = " order by b.reconnectDeadlineAt, b.id";

    /** 공개 목록 정렬(BC-D031): LIVE 다음 INTERRUPTED, startedAt 내림차순, 같으면 id 내림차순. */
    String PUBLIC_ORDER = " order by case when b.status = " + STATUS + ".LIVE then 0 else 1 end, b.startedAt desc, b.id desc";

    /**
     * 제목 부분 일치·대소문자 무시(BC-D032). {@code ilike}는 JPA 표준 JPQL이 아니라 Hibernate HQL 확장이며, PostgreSQL에서는
     * {@code ilike ... escape '\'}로 그대로 나간다. 패턴의 와일드카드 이스케이프는 Adapter가 한다.
     */
    String TITLE_ILIKE = " and b.title ilike :pattern escape '\\'";

    Optional<Broadcast> findByIdAndDeletedAtIsNull(Long id);

    Optional<Broadcast> findByStreamPathIdAndDeletedAtIsNull(String streamPathId);

    /** 방송과 사용한 세션 이력을 한 SQL로 읽는다. 이력이 없는 방송도 나오도록 LEFT JOIN이다. */
    @Query("select b from Broadcast b left join fetch b.usedStreamSessions where b.id = :id and b.deletedAt is null")
    Optional<Broadcast> findActiveWithSessionsById(@Param("id") Long id);

    Page<Broadcast> findByOwnerIdAndDeletedAtIsNull(Long ownerId, Pageable pageable);

    @Query(value = "select b from Broadcast b" + PUBLIC_WHERE + PUBLIC_ORDER,
            countQuery = "select count(b) from Broadcast b" + PUBLIC_WHERE)
    Page<Broadcast> findPublic(Pageable pageable);

    @Query(value = "select b from Broadcast b" + PUBLIC_WHERE + TITLE_ILIKE + PUBLIC_ORDER,
            countQuery = "select count(b) from Broadcast b" + PUBLIC_WHERE + TITLE_ILIKE)
    Page<Broadcast> findPublicByTitle(@Param("pattern") String pattern, Pageable pageable);

    /** 자동 종료 대상 첫 페이지(BC-D066). 상태는 부분 인덱스 조건과 맞도록 리터럴이다. */
    @Query("select b.id, b.reconnectDeadlineAt from Broadcast b" + EXPIRED_WHERE + EXPIRED_ORDER)
    List<Object[]> findExpiredInterruptedFirst(@Param("now") Instant now, Limit limit);

    /** 자동 종료 대상 다음 페이지: (마감, id)가 마지막으로 읽은 행보다 뒤인 것(keyset, BC-D067). */
    @Query("select b.id, b.reconnectDeadlineAt from Broadcast b" + EXPIRED_WHERE
            + " and (b.reconnectDeadlineAt > :afterDeadline"
            + " or (b.reconnectDeadlineAt = :afterDeadline and b.id > :afterId))" + EXPIRED_ORDER)
    List<Object[]> findExpiredInterruptedAfter(@Param("now") Instant now, @Param("afterDeadline") Instant afterDeadline,
                                               @Param("afterId") Long afterId, Limit limit);

    /** 주어진 방송 가운데 논리 삭제되지 않은 INTERRUPTED의 (id, 마감). 자동 종료 실패 기록 정리용(BC-D065 (4)). */
    @Query("select b.id, b.reconnectDeadlineAt from Broadcast b where b.id in :ids and b.status = " + STATUS
            + ".INTERRUPTED and b.deletedAt is null")
    List<Object[]> findInterruptedAmong(@Param("ids") Collection<Long> ids);

    /** 논리 삭제되지 않은 LIVE의 (id, 현재 세션). 기동 LIVE 대사 대상(BC-D063·BC-D064). */
    @Query("select b.id, b.activeStreamSessionId from Broadcast b where b.status = " + STATUS
            + ".LIVE and b.deletedAt is null order by b.id")
    List<Object[]> findLiveTargets();

    /** 논리 삭제되지 않은 LIVE의 (id, 현재 세션)을 id 순서로 나눠 읽는다(keyset, BC-D075). */
    @Query("select b.id, b.activeStreamSessionId from Broadcast b where b.status = " + STATUS
            + ".LIVE and b.deletedAt is null and b.id > :afterId order by b.id")
    List<Object[]> findLiveAfter(@Param("afterId") Long afterId, Limit limit);

    /** 주어진 방송 가운데 논리 삭제되지 않은 LIVE의 (id, 현재 세션). 대사 대상 정리용. */
    @Query("select b.id, b.activeStreamSessionId from Broadcast b where b.id in :ids and b.status = " + STATUS
            + ".LIVE and b.deletedAt is null")
    List<Object[]> findLiveAmong(@Param("ids") Collection<Long> ids);
}
