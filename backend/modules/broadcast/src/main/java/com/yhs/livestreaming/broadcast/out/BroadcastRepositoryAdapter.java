package com.yhs.livestreaming.broadcast.out;

import com.yhs.livestreaming.broadcast.app.BroadcastRepository;
import com.yhs.livestreaming.broadcast.domain.Broadcast;
import java.util.Optional;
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

    /** LIKE 와일드카드를 글자 그대로 찾도록 이스케이프한다. 이스케이프 문자 자신을 먼저 바꾼다. */
    private static String escapeLike(String keyword) {
        return keyword.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
