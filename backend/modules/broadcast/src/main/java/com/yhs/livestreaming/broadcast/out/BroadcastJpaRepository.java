package com.yhs.livestreaming.broadcast.out;

import com.yhs.livestreaming.broadcast.domain.Broadcast;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface BroadcastJpaRepository extends JpaRepository<Broadcast, Long> {

    String STATUS = "com.yhs.livestreaming.broadcast.domain.BroadcastStatus";

    /** 공개 목록 조건(BC-D031): 논리 삭제되지 않은 LIVE·INTERRUPTED. */
    String PUBLIC_WHERE = " where b.status in (" + STATUS + ".LIVE, " + STATUS + ".INTERRUPTED) and b.deletedAt is null";

    /** 공개 목록 정렬(BC-D031): LIVE 다음 INTERRUPTED, startedAt 내림차순, 같으면 id 내림차순. */
    String PUBLIC_ORDER = " order by case when b.status = " + STATUS + ".LIVE then 0 else 1 end, b.startedAt desc, b.id desc";

    /**
     * 제목 부분 일치·대소문자 무시(BC-D032). {@code ilike}는 JPA 표준 JPQL이 아니라 Hibernate HQL 확장이며, PostgreSQL에서는
     * {@code ilike ... escape '\'}로 그대로 나간다. 패턴의 와일드카드 이스케이프는 Adapter가 한다.
     */
    String TITLE_ILIKE = " and b.title ilike :pattern escape '\\'";

    Optional<Broadcast> findByIdAndDeletedAtIsNull(Long id);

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
}
