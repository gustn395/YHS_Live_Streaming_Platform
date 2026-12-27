package com.yhs.livestreaming.broadcast.out;

import com.yhs.livestreaming.broadcast.app.BroadcastInfoRepository;
import com.yhs.livestreaming.broadcast.app.api.BroadcastOverview;
import com.yhs.livestreaming.broadcast.app.api.StartedBroadcast;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Repository;

/** {@link BroadcastInfoRepository}의 JPA 구현(BC-D080). */
@Repository
public class BroadcastInfoRepositoryAdapter implements BroadcastInfoRepository {

    private final BroadcastInfoJpaRepository jpa;

    public BroadcastInfoRepositoryAdapter(BroadcastInfoJpaRepository jpa) {
        this.jpa = jpa;
    }

    @Override
    public List<BroadcastOverview> findOverviews(Collection<Long> broadcastIds) {
        return jpa.findOverviews(broadcastIds).stream()
                .map(row -> new BroadcastOverview((Long) row[0], (String) row[1], (Instant) row[2], (Instant) row[3]))
                .toList();
    }

    @Override
    public List<StartedBroadcast> findStarted(Instant afterStartedAt, long afterBroadcastId, Instant startedBefore,
                                              int limit) {
        return jpa.findStarted(afterStartedAt, afterBroadcastId, startedBefore, Limit.of(limit)).stream()
                .map(row -> new StartedBroadcast((Long) row[0], (Long) row[1], (String) row[2], (Instant) row[3],
                        (Instant) row[4]))
                .toList();
    }
}
