package com.yhs.livestreaming.broadcast.app;

import com.yhs.livestreaming.broadcast.app.api.BroadcastInfoQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastOverview;
import com.yhs.livestreaming.broadcast.app.api.StartedBroadcast;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** {@link BroadcastInfoQueryApi} 구현(BC-D080~BC-D082). 입력 규칙과 시각 정규화만 맡고 조회는 저장소가 한다. */
@Service
@Transactional(readOnly = true)
public class BroadcastInfoQueryService implements BroadcastInfoQueryApi {

    private final BroadcastInfoRepository repository;

    public BroadcastInfoQueryService(BroadcastInfoRepository repository) {
        this.repository = repository;
    }

    @Override
    public Optional<BroadcastOverview> findOverview(long broadcastId) {
        return repository.findOverviews(Set.of(broadcastId)).stream().findFirst();
    }

    @Override
    public List<BroadcastOverview> findOverviews(Collection<Long> broadcastIds) {
        Objects.requireNonNull(broadcastIds, "broadcastIds");
        if (broadcastIds.size() > MAX_BATCH_SIZE) {
            throw new IllegalArgumentException(
                    "한 번에 조회할 수 있는 방송은 " + MAX_BATCH_SIZE + "개까지다: " + broadcastIds.size());
        }
        if (broadcastIds.isEmpty()) {
            return List.of();
        }
        return repository.findOverviews(Set.copyOf(broadcastIds));
    }

    /**
     * DB와 도메인의 정밀도가 마이크로초라, 더 작은 값을 드라이버의 반올림에 맡기지 않고 여기서 버린다. 커서와 상한에 같은 규칙을 써야 이전 회차의
     * 상한과 다음 회차의 시작이 같은 값에서 만난다(BC-D082 (3)·(6)).
     */
    @Override
    public List<StartedBroadcast> findStartedBroadcasts(Instant afterStartedAt, long afterBroadcastId,
                                                        Instant startedBefore, int limit) {
        if (limit < 1 || limit > MAX_BATCH_SIZE) {
            throw new IllegalArgumentException("조회 개수는 1~" + MAX_BATCH_SIZE + "이어야 한다: " + limit);
        }
        return repository.findStarted(afterStartedAt.truncatedTo(ChronoUnit.MICROS), afterBroadcastId,
                startedBefore.truncatedTo(ChronoUnit.MICROS), limit);
    }
}
