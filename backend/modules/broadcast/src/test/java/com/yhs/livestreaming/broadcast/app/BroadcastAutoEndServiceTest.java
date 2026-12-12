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
 * BC-T068·T069(자동 종료 몫): 방송별 실패 격리, 한 주기 100건 상한, 백오프·포기 대상은 정렬 순서대로 읽으며 건너뜀(keyset 페이지,
 * 마지막으로 읽은 행 기준·주기 기준 시각 고정), 기록 제거, 낙관적 잠금 충돌은 실패가 아님, 커밋 불명확 뒤 다음 시도는 최신 상태로
 * 판정(BC-D062·BC-D065·BC-D066). 실제 SQL·트랜잭션은 저장소·app 통합 테스트가 맡는다.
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

        // 백오프 중에는 조회돼도 건너뛴다(다시 읽지 않는다)
        service.runOnce();
        assertThat(repository.lastScannedIds).containsExactly(1L);
        assertThat(repository.lastProcessedIds).isEmpty();

        // 백오프가 끝나면 다시 시도하고, 성공하면 기록을 지운다
        repository.failingIds.clear();
        clock.advance(Duration.ofSeconds(5));
        service.runOnce();
        assertThat(failing.getStatus()).isEqualTo(BroadcastStatus.ENDED);
        assertThat(repository.trackedQueries).hasSize(2); // 기록이 남아 있던 두 주기만 정리 조회
        clock.advance(Duration.ofSeconds(1));
        service.runOnce();
        assertThat(repository.trackedQueries).hasSize(2); // 성공으로 기록이 지워져 더 조회하지 않는다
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

        assertThat(repository.trackedQueries).isEmpty(); // 실패 기록 없음(기록이 있으면 정리 조회가 나간다)
        assertThat(repository.lastScannedIds).containsExactly(1L);
    }

    @Test
    void recordOfVanishedTargetIsRemovedEvenWhileExcludedFromQuery() { // BC-T068
        Broadcast failing = expiredBroadcast(1L, T0.minusSeconds(1_000));
        repository.failingIds.add(1L);
        BroadcastAutoEndService service = service();
        service.runOnce();

        failing.end(T0); // 다른 경로(명시적 종료)로 끝남: 대상 소멸
        service.runOnce();
        service.runOnce();

        assertThat(repository.trackedQueries).containsExactly(List.of(1L)); // 소멸을 확인한 뒤 기록이 지워짐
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

        assertThat(repository.lastProcessedIds).containsExactly(1L);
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
        assertThat(repository.lastScannedIds).isEmpty();
        service.runOnce();
        assertThat(repository.trackedQueries).hasSize(1);
        assertThat(published).hasSize(eventsAfterFirst);
    }

    @Test
    void fullyExcludedFirstPageIsSkippedAndNextPageIsProcessed() { // BC-T069, CodeRabbit R4
        for (long id = 1; id <= 100; id++) {
            expiredBroadcast(id, T0.minusSeconds(2_000)); // 마감이 가장 이른 100건
        }
        Broadcast later = expiredBroadcast(101L, T0.minusSeconds(1_000));
        for (long id = 1; id <= 100; id++) {
            repository.failingIds.add(id);
        }
        BroadcastAutoEndService service = service();
        service.runOnce(); // 앞 100건 모두 실패 → 백오프

        service.runOnce();

        assertThat(later.getStatus()).isEqualTo(BroadcastStatus.ENDED);
        assertThat(repository.lastProcessedIds).containsExactly(101L);
        ExpiryTarget lastOfFirstPage = new ExpiryTarget(100L, T0.minusSeconds(2_000).plusSeconds(180));
        assertThat(repository.lastCycleCursors).containsExactly(null, lastOfFirstPage); // 마지막으로 읽은 행 기준
    }

    @Test
    void sameDeadlinePagesFollowIdOrderWithoutGapOrDuplicate() { // BC-T069, CodeRabbit R4
        for (long id = 1; id <= 250; id++) {
            expiredBroadcast(id, T0.minusSeconds(1_000)); // 모두 같은 마감
        }
        for (long id = 1; id <= 150; id++) {
            repository.failingIds.add(id);
        }
        BroadcastAutoEndService service = service();
        service.runOnce(); // 1~100 실패

        service.runOnce(); // 1~100 건너뜀, 101~150 실패, 151~200 종료(합계 100건)

        assertThat(repository.lastScannedIds).isEqualTo(range(1, 200));
        assertThat(repository.lastProcessedIds).isEqualTo(range(101, 200));
        assertThat(repository.stored.get(201L).getStatus()).isEqualTo(BroadcastStatus.INTERRUPTED);

        service.runOnce(); // 1~150 건너뜀, 201~250 종료

        assertThat(repository.lastProcessedIds).isEqualTo(range(201, 250));
        assertThat(repository.stored.subMap(151L, true, 250L, true).values())
                .allSatisfy(broadcast -> assertThat(broadcast.getStatus()).isEqualTo(BroadcastStatus.ENDED));
    }

    @Test
    void oneCycleUsesTheSameQueryTimeForEveryPage() { // CodeRabbit R4: 주기 기준 시각 고정
        for (long id = 1; id <= 100; id++) {
            expiredBroadcast(id, T0.minusSeconds(2_000));
            repository.failingIds.add(id);
        }
        BroadcastAutoEndService service = service();
        service.runOnce();
        repository.advanceClockOnQuery = Duration.ofSeconds(1); // 페이지를 읽는 동안 시간이 흐른다
        Broadcast dueDuringCycle = expiredBroadcast(101L, T0.minusSeconds(180).plusMillis(500)); // 기준 시각 뒤 마감

        service.runOnce();

        assertThat(repository.lastCycleNows).hasSize(2).containsOnly(T0);
        assertThat(dueDuringCycle.getStatus()).isEqualTo(BroadcastStatus.INTERRUPTED);
    }

    private static List<Long> range(long from, long to) {
        return java.util.stream.LongStream.rangeClosed(from, to).boxed().toList();
    }

    /**
     * id별 방송을 들고 있는 저장소 대역. 만료 조회는 SQL과 같은 조건·정렬·keyset을 메모리에서 흉내 내고, 주기(첫 페이지 조회부터)마다
     * 받은 기준 시각·cursor, 돌려준 행(읽은 행), 다시 읽은 방송(처리한 행)을 기록한다.
     */
    private final class FakeRepository implements BroadcastRepository {
        private static final Comparator<ExpiryTarget> ORDER = Comparator.comparing(ExpiryTarget::reconnectDeadlineAt)
                .thenComparing(ExpiryTarget::broadcastId);

        final TreeMap<Long, Broadcast> stored = new TreeMap<>();
        final Set<Long> failingIds = new HashSet<>();
        final List<List<Long>> trackedQueries = new ArrayList<>();
        List<Instant> lastCycleNows = new ArrayList<>();
        List<ExpiryTarget> lastCycleCursors = new ArrayList<>();
        List<Long> lastScannedIds = new ArrayList<>();
        List<Long> lastProcessedIds = new ArrayList<>();
        Duration advanceClockOnQuery = Duration.ZERO;
        int lastLimit;

        @Override
        public List<ExpiryTarget> findExpiredInterrupted(Instant now, ExpiryTarget after, int limit) {
            if (after == null) { // 새 주기
                lastCycleNows = new ArrayList<>();
                lastCycleCursors = new ArrayList<>();
                lastScannedIds = new ArrayList<>();
                lastProcessedIds = new ArrayList<>();
            }
            lastCycleNows.add(now);
            lastCycleCursors.add(after);
            lastLimit = limit;
            clock.advance(advanceClockOnQuery);
            List<ExpiryTarget> found = interrupted(stored.keySet()).stream()
                    .filter(target -> !target.reconnectDeadlineAt().isAfter(now))
                    .filter(target -> after == null || ORDER.compare(target, after) > 0)
                    .sorted(ORDER)
                    .limit(limit)
                    .toList();
            found.forEach(target -> lastScannedIds.add(target.broadcastId()));
            return found;
        }

        @Override
        public List<ExpiryTarget> findInterruptedAmong(Collection<Long> ids) {
            trackedQueries.add(List.copyOf(ids));
            return interrupted(ids);
        }

        private List<ExpiryTarget> interrupted(Collection<Long> ids) {
            return ids.stream().filter(stored::containsKey)
                    .filter(id -> stored.get(id).getStatus() == BroadcastStatus.INTERRUPTED)
                    .map(id -> new ExpiryTarget(id, stored.get(id).getReconnectDeadlineAt()))
                    .toList();
        }

        @Override
        public Optional<Broadcast> findActiveByStreamPathId(String streamPathId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<Broadcast> findActiveWithSessionsById(Long id) {
            lastProcessedIds.add(id);
            if (failingIds.contains(id)) {
                throw new DataAccessResourceFailureException("조회 실패");
            }
            return Optional.ofNullable(stored.get(id));
        }

        @Override
        public List<ReconcileTarget> findLiveAfter(long afterId, int limit) {
            throw new UnsupportedOperationException();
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
