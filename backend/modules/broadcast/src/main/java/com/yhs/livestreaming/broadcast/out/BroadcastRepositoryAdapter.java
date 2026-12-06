package com.yhs.livestreaming.broadcast.out;

import com.yhs.livestreaming.broadcast.app.BroadcastRepository;
import com.yhs.livestreaming.broadcast.app.ExpiryTarget;
import com.yhs.livestreaming.broadcast.app.ReconcileTarget;
import com.yhs.livestreaming.broadcast.domain.Broadcast;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Repository;

/** {@link BroadcastRepository}의 JPA 구현. 낙관적 잠금 실패는 Spring의 {@code ObjectOptimisticLockingFailureException}으로 그대로 올린다. */
@Repository
public class BroadcastRepositoryAdapter implements BroadcastRepository {

    /** 내 방송 정렬(BC-D025): 같은 createdAt이면 id로 안정 정렬한다. */
    private static final Sort MY_BROADCASTS_ORDER = Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"));

    private final BroadcastJpaRepository jpa;
    private final EntityManager entityManager;

    public BroadcastRepositoryAdapter(BroadcastJpaRepository jpa, EntityManager entityManager) {
        this.jpa = jpa;
        this.entityManager = entityManager;
    }

    @Override
    public Broadcast save(Broadcast broadcast) {
        return jpa.save(broadcast);
    }

    @Override
    public Optional<Broadcast> findById(Long id) {
        return jpa.findById(id);
    }

    @Override
    public Optional<Broadcast> findActiveById(Long id) {
        return jpa.findByIdAndDeletedAtIsNull(id);
    }

    @Override
    public Optional<Broadcast> findActiveWithSessionsById(Long id) {
        return jpa.findActiveWithSessionsById(id);
    }

    @Override
    public Page<Broadcast> findActiveByOwner(Long ownerId, int page, int size) {
        return jpa.findByOwnerIdAndDeletedAtIsNull(ownerId, PageRequest.of(page, size, MY_BROADCASTS_ORDER));
    }

    /** 공개 목록(BC-D031·BC-D032). 정렬은 쿼리에 고정돼 있다. keyword가 null이면 검색하지 않는다. */
    @Override
    public Page<Broadcast> findPublic(String keyword, int page, int size) {
        PageRequest pageable = PageRequest.of(page, size);
        if (keyword == null) {
            return jpa.findPublic(pageable);
        }
        return jpa.findPublicByTitle("%" + escapeLike(keyword) + "%", pageable);
    }

    /**
     * 자동 종료 대상(BC-D062·BC-D066): 논리 삭제되지 않은 INTERRUPTED이고 마감이 지난 방송을 마감·id 오름차순으로 limit건. 제외는
     * (방송 ID, 마감) 쌍이라 같은 방송의 새 중단 주기는 빠지지 않는다. 상태는 부분 인덱스 조건과 맞도록 JPQL 리터럴로 둔다.
     */
    @Override
    public List<ExpiryTarget> findExpiredInterrupted(Instant now, Collection<ExpiryTarget> excluded, int limit) {
        StringBuilder jpql = new StringBuilder("select b.id, b.reconnectDeadlineAt from Broadcast b"
                + " where b.status = " + BroadcastJpaRepository.STATUS + ".INTERRUPTED and b.deletedAt is null"
                + " and b.reconnectDeadlineAt <= :now");
        List<ExpiryTarget> exclusions = List.copyOf(excluded);
        for (int i = 0; i < exclusions.size(); i++) {
            jpql.append(" and not (b.id = :excludedId").append(i)
                    .append(" and b.reconnectDeadlineAt = :excludedDeadline").append(i).append(')');
        }
        jpql.append(" order by b.reconnectDeadlineAt, b.id");
        TypedQuery<Object[]> query = entityManager.createQuery(jpql.toString(), Object[].class)
                .setParameter("now", now)
                .setMaxResults(limit);
        for (int i = 0; i < exclusions.size(); i++) {
            query.setParameter("excludedId" + i, exclusions.get(i).broadcastId());
            query.setParameter("excludedDeadline" + i, exclusions.get(i).reconnectDeadlineAt());
        }
        return query.getResultList().stream()
                .map(row -> new ExpiryTarget((Long) row[0], (Instant) row[1]))
                .toList();
    }

    /** 실패 기록 정리용: 주어진 방송 가운데 논리 삭제되지 않은 INTERRUPTED의 현재 마감. */
    @Override
    public List<ExpiryTarget> findInterruptedAmong(Collection<Long> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return jpa.findInterruptedAmong(ids).stream()
                .map(row -> new ExpiryTarget((Long) row[0], (Instant) row[1]))
                .toList();
    }

    /** LIVE 대사 대상(BC-D063): 논리 삭제되지 않은 LIVE 방송과 현재 세션. */
    @Override
    public List<ReconcileTarget> findLiveTargets() {
        return toReconcileTargets(jpa.findLiveTargets());
    }

    /** 대사 대상 정리용: 주어진 방송 가운데 논리 삭제되지 않은 LIVE와 현재 세션. */
    @Override
    public List<ReconcileTarget> findLiveAmong(Collection<Long> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return toReconcileTargets(jpa.findLiveAmong(ids));
    }

    private static List<ReconcileTarget> toReconcileTargets(List<Object[]> rows) {
        return rows.stream().map(row -> new ReconcileTarget((Long) row[0], (UUID) row[1])).toList();
    }

    /** LIKE 와일드카드를 글자 그대로 찾도록 이스케이프한다. 이스케이프 문자 자신을 먼저 바꾼다. */
    private static String escapeLike(String keyword) {
        return keyword.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
