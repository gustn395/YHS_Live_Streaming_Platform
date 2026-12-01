package com.yhs.livestreaming.broadcast.out;

import com.yhs.livestreaming.broadcast.app.BroadcastRepository;
import com.yhs.livestreaming.broadcast.domain.Broadcast;
import java.util.Optional;
import org.springframework.stereotype.Repository;

/** {@link BroadcastRepository}의 JPA 구현. 낙관적 잠금 실패는 Spring의 {@code ObjectOptimisticLockingFailureException}으로 그대로 올린다. */
@Repository
public class BroadcastRepositoryAdapter implements BroadcastRepository {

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
}
