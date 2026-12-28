package com.yhs.livestreaming.broadcast.out;

import com.yhs.livestreaming.broadcast.app.BroadcastRepository;
import com.yhs.livestreaming.broadcast.app.ExpiryTarget;
import com.yhs.livestreaming.broadcast.app.ReconcileTarget;
import com.yhs.livestreaming.broadcast.domain.Broadcast;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Repository;

/** {@link BroadcastRepository}의 JPA 구현. 낙관적 잠금 실패는 Spring의 {@code ObjectOptimisticLockingFailureException}으로 그대로 올린다. */
@Repository
public class BroadcastRepositoryAdapter implements BroadcastRepository {

    /** 내 방송 정렬(BC-D025): 같은 createdAt이면 id로 안정 정렬한다. */
    private static final Sort MY_BROADCASTS_ORDER = Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"));

    /**
     * ID 목록 조회 한 번에 넣는 최대 ID 수. 목록이 커도 문장마다 바인드 파라미터 수를 제한해, 드라이버·DB 상한에 걸려 주기 전체가
     * 실패하지 않게 한다(BC-W10 CodeRabbit R4·R5).
     */
    static final int ID_CHUNK_SIZE = 1_000;

    private final BroadcastJpaRepository jpa;

    public BroadcastRepositoryAdapter(BroadcastJpaRepository jpa) {
        this.jpa = jpa;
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
    public Optional<Broadcast> findActiveByStreamPathId(String streamPathId) {
        return jpa.findByStreamPathIdAndDeletedAtIsNull(streamPathId);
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
     * 자동 종료 대상 한 페이지(BC-D062·BC-D066·BC-D067): 논리 삭제되지 않은 INTERRUPTED이고 마감이 지난 방송을 마감·id 오름차순으로 limit건.
     * {@code after}(마지막으로 읽은 행)가 있으면 그 뒤부터 읽는다. 쿼리 모양과 파라미터 수는 제외 대상 수와 무관하다(BC-W10 CodeRabbit R4).
     */
    @Override
    public List<ExpiryTarget> findExpiredInterrupted(Instant now, ExpiryTarget after, int limit) {
        List<Object[]> rows = after == null
                ? jpa.findExpiredInterruptedFirst(now, Limit.of(limit))
                : jpa.findExpiredInterruptedAfter(now, after.reconnectDeadlineAt(), after.broadcastId(), Limit.of(limit));
        return toExpiryTargets(rows);
    }

    /** 실패 기록 정리용: 주어진 방송 가운데 논리 삭제되지 않은 INTERRUPTED의 현재 마감. */
    @Override
    public List<ExpiryTarget> findInterruptedAmong(Collection<Long> ids) {
        return toExpiryTargets(inChunks(ids, jpa::findInterruptedAmong));
    }

    /** LIVE 대사 대상(BC-D063): 논리 삭제되지 않은 LIVE 방송과 현재 세션. */
    @Override
    public List<ReconcileTarget> findLiveTargets() {
        return toReconcileTargets(jpa.findLiveTargets());
    }

    /** 다른 모듈의 LIVE 조회용(BC-D075, BC-D085): 방송 ID 순서의 LIVE 한 묶음. */
    @Override
    public List<ReconcileTarget> findLiveAfter(long afterId, int limit) {
        return toReconcileTargets(jpa.findLiveAfter(afterId, Limit.of(limit)));
    }

    /** 대사 대상 정리용: 주어진 방송 가운데 논리 삭제되지 않은 LIVE와 현재 세션. */
    @Override
    public List<ReconcileTarget> findLiveAmong(Collection<Long> ids) {
        return toReconcileTargets(inChunks(ids, jpa::findLiveAmong));
    }

    /** ID를 {@value #ID_CHUNK_SIZE}개씩 나눠 조회하고 결과를 합친다. 빈 목록이면 조회하지 않는다. */
    private static List<Object[]> inChunks(Collection<Long> ids, Function<List<Long>, List<Object[]>> query) {
        List<Long> all = List.copyOf(ids);
        List<Object[]> rows = new ArrayList<>();
        for (int from = 0; from < all.size(); from += ID_CHUNK_SIZE) {
            rows.addAll(query.apply(all.subList(from, Math.min(from + ID_CHUNK_SIZE, all.size()))));
        }
        return rows;
    }

    private static List<ExpiryTarget> toExpiryTargets(List<Object[]> rows) {
        return rows.stream().map(row -> new ExpiryTarget((Long) row[0], (Instant) row[1])).toList();
    }

    private static List<ReconcileTarget> toReconcileTargets(List<Object[]> rows) {
        return rows.stream().map(row -> new ReconcileTarget((Long) row[0], (UUID) row[1])).toList();
    }

    /** LIKE 와일드카드를 글자 그대로 찾도록 이스케이프한다. 이스케이프 문자 자신을 먼저 바꾼다. */
    private static String escapeLike(String keyword) {
        return keyword.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
