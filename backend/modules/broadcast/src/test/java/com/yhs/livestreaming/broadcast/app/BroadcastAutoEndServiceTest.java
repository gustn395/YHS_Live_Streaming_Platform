package com.yhs.livestreaming.broadcast.app;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.broadcast.app.MaintenanceFailureTrackerTest.MovableClock;
import com.yhs.livestreaming.broadcast.app.api.BroadcastEndedEvent;
import com.yhs.livestreaming.broadcast.domain.Broadcast;
import com.yhs.livestreaming.broadcast.domain.BroadcastStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.domain.Page;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

/**
 * BC-T068·T069(자동 종료 몫): 방송별 실패 격리, 한 주기 100건 상한, 백오프·포기 대상의 조회 제외와 기록 제거, 낙관적 잠금 충돌은 실패가
 * 아님, 커밋 불명확 뒤 다음 시도는 최신 상태로 판정(BC-D062·BC-D065·BC-D066). 실제 SQL·트랜잭션은 저장소·app 통합 테스트가 맡는다.
 */
class BroadcastAutoEndServiceTest {

    private static final Instant T0 = Instant.parse("2026-12-05T06:00:00Z");

    private final MovableClock clock = new MovableClock(T0);
    private final FakeRepository repository = new FakeRepository();
    private final List<Object> published = new ArrayList<>();

    /** 시작 → 중단까지 한 방송. 마감 = 중단 + 180초가 지금보다 과거가 되도록 중단 시각을 정한다. */
    private Broadcast expiredBroadcast(long id, Instant interruptedAt) {
        Broadcast broadcast = Broadcast.create(1L, "방송", null, String.format("%032d", id));
        UUID session = UUID.randomUUID();
        broadcast.start(session, interruptedAt.minusSeconds(60));
        broadcast.interrupt(session, interruptedAt);
        repository.stored.put(id, broadcast);
        return broadcast;
    }

    private BroadcastAutoEndService service(TransactionOperations transactions) {
        BroadcastLifecycleService lifecycle = new BroadcastLifecycleService(repository, null, clock, published::add,
                transactions);
        return new BroadcastAutoEndService(repository, lifecycle, clock);
    }

    private BroadcastAutoEndService service() {
        return service(TransactionOperations.withoutTransaction());
    }

    @Test
    void endsDueBroadcastsInBatchesOfAtMostOneHundred() { // BC-T069
        for (long id = 1; id <= 101; id++) {
            expiredBroadcast(id, T0.minusSeconds(1_000));
        }
        BroadcastAutoEndService service = service();

        service.runOnce();

        assertThat(repository.lastLimit).isEqualTo(100);
        assertThat(published).hasSize(100);
        assertThat(repository.stored.get(101L).getStatus()).isEqualTo(BroadcastStatus.INTERRUPTED);

        service.runOnce();

        assertThat(published).hasSize(101).allSatisfy(event -> assertThat(event).isInstanceOf(BroadcastEndedEvent.class));
        assertThat(repository.stored.get(101L).getStatus()).isEqualTo(BroadcastStatus.ENDED);
    }

    @Test
    void failureOfOneBroadcastDoesNotStopOthersAndBacksOff() { // BC-T068
        Broadcast failing = expiredBroadcast(1L, T0.minusSeconds(1_000));
        expiredBroadcast(2L, T0.minusSeconds(900));
        repository.failingIds.add(1L);
        BroadcastAutoEndService service = service();

        service.runOnce();

        assertThat(repository.stored.get(2L).getStatus()).isEqualTo(BroadcastStatus.ENDED);
        assertThat(failing.getStatus()).isEqualTo(BroadcastStatus.INTERRUPTED);

        // 백오프 중에는 SQL 조회에서 빠진다
        service.runOnce();
        assertThat(repository.lastExcluded).containsExactly(new ExpiryTarget(1L, failing.getReconnectDeadlineAt()));
        assertThat(repository.lastReturnedIds).isEmpty();

        // 백오프가 끝나면 다시 시도하고, 성공하면 기록을 지운다
        repository.failingIds.clear();
        clock.advance(Duration.ofSeconds(5));
        service.runOnce();
        assertThat(failing.getStatus()).isEqualTo(BroadcastStatus.ENDED);
        clock.advance(Duration.ofSeconds(1));
        service.runOnce();
        assertThat(repository.lastExcluded).isEmpty();
    }

    @Test
    void optimisticLockConflictIsNotCountedAsFailure() { // BC-T068
        expiredBroadcast(1L, T0.minusSeconds(1_000));
        BroadcastAutoEndService service = service(new TransactionOperations() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                throw new ObjectOptimisticLockingFailureException(Broadcast.class, 1L);
            }
        });

        service.runOnce();
        service.runOnce();

        assertThat(repository.lastExcluded).isEmpty();
        assertThat(repository.lastReturnedIds).containsExactly(1L);
    }

    @Test
    void recordOfVanishedTargetIsRemovedEvenWhileExcludedFromQuery() { // BC-T068
        Broadcast failing = expiredBroadcast(1L, T0.minusSeconds(1_000));
        repository.failingIds.add(1L);
        BroadcastAutoEndService service = service();
        service.runOnce();

        failing.end(T0); // 다른 경로(명시적 종료)로 끝남: 대상 소멸
        service.runOnce();

        assertThat(repository.lastExcluded).isEmpty();
    }

    @Test
    void failureOfPreviousInterruptionCycleDoesNotExcludeNewCycle() { // BC-T068
        Broadcast broadcast = expiredBroadcast(1L, T0.minusSeconds(1_000));
        repository.failingIds.add(1L);
        BroadcastAutoEndService service = service();
        service.runOnce();
        repository.failingIds.clear();

        // 재연결 뒤 다시 중단돼 새 마감도 지남(테스트는 Entity를 직접 옮긴다)
        broadcast.resume(UUID.randomUUID(), T0.minusSeconds(900));
        broadcast.interrupt(broadcast.getActiveStreamSessionId(), T0.minusSeconds(800));

        service.runOnce(); // 이전 주기의 백오프(5초) 안이지만 새 주기는 대상이다

        assertThat(repository.lastExcluded).isEmpty();
        assertThat(broadcast.getStatus()).isEqualTo(BroadcastStatus.ENDED);
        assertThat(broadcast.getEndedAt()).isEqualTo(T0.minusSeconds(800).plusSeconds(180));
    }

    @Test
    void commitOutcomeUnknownIsRetriedAgainstLatestState() { // BC-T068, BC-D065 (5)
        Broadcast broadcast = expiredBroadcast(1L, T0.minusSeconds(1_000));
        // 변경은 적용됐지만(커밋됐을 수 있음) 호출자는 예외를 받는다
        BroadcastAutoEndService service = service(new TransactionOperations() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                action.doInTransaction(null);
                throw new DataAccessResourceFailureException("commit 응답 유실");
            }
        });

        service.runOnce();
        assertThat(broadcast.getStatus()).isEqualTo(BroadcastStatus.ENDED);
        int eventsAfterFirst = published.size();

        clock.advance(Duration.ofSeconds(5));
        service.runOnce();

        // 최신 상태(ENDED)를 다시 읽어 대상에서 빠지고 기록도 지워진다. 같은 종료를 다시 하지 않는다.
        assertThat(repository.lastExcluded).isEmpty();
        assertThat(repository.lastReturnedIds).isEmpty();
        assertThat(published).hasSize(eventsAfterFirst);
    }

    /** id별 방송을 들고 있는 저장소 대역. 만료 조회는 SQL과 같은 조건·정렬·제외를 메모리에서 흉내 낸다. */
    private static final class FakeRepository implements BroadcastRepository {
        final TreeMap<Long, Broadcast> stored = new TreeMap<>();
        final Set<Long> failingIds = new HashSet<>();
        Collection<ExpiryTarget> lastExcluded = List.of();
        List<Long> lastReturnedIds = List.of();
        int lastLimit;

        @Override
        public List<ExpiryTarget> findExpiredInterrupted(Instant now, Collection<ExpiryTarget> excluded, int limit) {
            lastExcluded = List.copyOf(excluded);
            lastLimit = limit;
            List<ExpiryTarget> found = interrupted(stored.keySet()).stream()
                    .filter(target -> !target.reconnectDeadlineAt().isAfter(now))
                    .filter(target -> !excluded.contains(target))
                    .sorted(Comparator.comparing(ExpiryTarget::reconnectDeadlineAt)
                            .thenComparing(ExpiryTarget::broadcastId))
                    .limit(limit)
                    .toList();
            lastReturnedIds = found.stream().map(ExpiryTarget::broadcastId).toList();
            return found;
        }

        @Override
        public List<ExpiryTarget> findInterruptedAmong(Collection<Long> ids) {
            return interrupted(ids);
        }

        private List<ExpiryTarget> interrupted(Collection<Long> ids) {
            return ids.stream().filter(stored::containsKey)
                    .filter(id -> stored.get(id).getStatus() == BroadcastStatus.INTERRUPTED)
                    .map(id -> new ExpiryTarget(id, stored.get(id).getReconnectDeadlineAt()))
                    .toList();
        }

        @Override
        public Optional<Broadcast> findActiveWithSessionsById(Long id) {
            if (failingIds.contains(id)) {
                throw new DataAccessResourceFailureException("조회 실패");
            }
            return Optional.ofNullable(stored.get(id));
        }

        @Override
        public List<ReconcileTarget> findLiveTargets() {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<ReconcileTarget> findLiveAmong(Collection<Long> ids) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Broadcast save(Broadcast broadcast) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<Broadcast> findById(Long id) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<Broadcast> findActiveById(Long id) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Page<Broadcast> findActiveByOwner(Long ownerId, int page, int size) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Page<Broadcast> findPublic(String keyword, int page, int size) {
            throw new UnsupportedOperationException();
        }
    }
}
