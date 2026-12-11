package com.yhs.livestreaming.broadcast.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.broadcast.app.MaintenanceFailureTrackerTest.MovableClock;
import com.yhs.livestreaming.broadcast.app.api.ActiveStreamLookup;
import com.yhs.livestreaming.broadcast.app.api.ActiveStreamStatus;
import com.yhs.livestreaming.broadcast.app.api.BroadcastInterruptedEvent;
import com.yhs.livestreaming.broadcast.domain.Broadcast;
import com.yhs.livestreaming.broadcast.domain.BroadcastStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.BiFunction;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.data.domain.Page;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

/**
 * BC-T025·T068·T069(대사 몫): 기동 뒤 1회 LIVE 대사(BC-D063·BC-D064). 세션 단위 조회, 같은 세션의 LIVE만 중단, 조회 불가·실패는 백오프 뒤
 * 재처리하고 연속 8회면 포기(BC-D065), 한 번에 100건(BC-D066), 대상이 끝나도 스냅샷을 다시 만들지 않음. 트랜잭션 밖 조회·실행 스레드는
 * app 통합 테스트와 실행기 테스트가 맡는다.
 */
@ExtendWith(OutputCaptureExtension.class)
class BroadcastReconciliationServiceTest {

    private static final Instant T0 = Instant.parse("2026-12-05T06:00:00Z");

    private final MovableClock clock = new MovableClock(T0);
    private final FakeRepository repository = new FakeRepository();
    private final List<Object> published = new ArrayList<>();
    private final Map<Long, Integer> lookups = new HashMap<>();
    private BiFunction<Long, UUID, ActiveStreamStatus> port = (id, session) -> ActiveStreamStatus.ACTIVE;

    private final ActiveStreamLookup countingPort = (id, session) -> {
        lookups.merge(id, 1, Integer::sum);
        return port.apply(id, session);
    };

    private Broadcast live(long id) {
        Broadcast broadcast = Broadcast.create(1L, "방송", null, String.format("%032d", id));
        broadcast.start(UUID.randomUUID(), T0.minusSeconds(600));
        repository.stored.put(id, broadcast);
        return broadcast;
    }

    private BroadcastReconciliationService service(ActiveStreamLookup lookup, TransactionOperations transactions) {
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        if (lookup != null) {
            beans.addBean("activeStreamLookup", lookup);
        }
        BroadcastLifecycleService lifecycle = new BroadcastLifecycleService(repository, null, clock, published::add,
                transactions);
        return new BroadcastReconciliationService(repository, lifecycle, beans.getBeanProvider(ActiveStreamLookup.class),
                clock);
    }

    private ReconciliationRun start() {
        return service(countingPort, TransactionOperations.withoutTransaction()).start().orElseThrow();
    }

    private int totalLookups() {
        return lookups.values().stream().mapToInt(Integer::intValue).sum();
    }

    @Test
    void withoutPortImplementationNothingIsPreparedAndWarns(CapturedOutput output) { // BC-T025
        live(1L);

        Optional<ReconciliationRun> run = service(null, TransactionOperations.withoutTransaction()).start();

        assertThat(run).isEmpty();
        assertThat(repository.liveTargetQueries).isZero();
        assertThat(output.getAll()).contains("WARN").contains("ActiveStreamLookup");
    }

    @Test
    void snapshotIsTakenOnFirstStepNotOnStart() { // BC-T069: 기동 이벤트 스레드에서는 작업 등록만
        live(1L);

        ReconciliationRun run = start();
        assertThat(repository.liveTargetQueries).isZero();
        assertThat(run.isFinished()).isFalse();

        run.step();
        assertThat(repository.liveTargetQueries).isOne();
    }

    @Test
    void activeIsKeptAndInactiveSameSessionIsInterruptedAtCheckTime() { // BC-T025
        Broadcast active = live(1L);
        Broadcast inactive = live(2L);
        UUID inactiveSession = inactive.getActiveStreamSessionId();
        port = (id, session) -> id == 2L ? ActiveStreamStatus.INACTIVE : ActiveStreamStatus.ACTIVE;
        ReconciliationRun run = start();

        run.step();

        assertThat(active.getStatus()).isEqualTo(BroadcastStatus.LIVE);
        assertThat(inactive.getStatus()).isEqualTo(BroadcastStatus.INTERRUPTED);
        assertThat(inactive.getInterruptedAt()).isEqualTo(T0);
        assertThat(inactive.getReconnectDeadlineAt()).isEqualTo(T0.plusSeconds(180));
        assertThat(published).singleElement().isInstanceOfSatisfying(BroadcastInterruptedEvent.class,
                event -> assertThat(event.streamSessionId()).isEqualTo(inactiveSession));
        assertThat(run.isFinished()).isTrue();
    }

    @Test
    void lookupIsForTheSnapshotSessionAndReconnectedNewSessionIsNotInterrupted() { // BC-T025, BC-D063 (3)
        Broadcast broadcast = live(1L);
        UUID first = broadcast.getActiveStreamSessionId();
        UUID second = UUID.randomUUID();
        List<UUID> askedSessions = new ArrayList<>();
        port = (id, session) -> {
            askedSessions.add(session);
            // 조회와 전이 사이에 이전 세션이 끊기고 새 세션으로 재연결됨
            broadcast.interrupt(first, T0.minusSeconds(30));
            broadcast.resume(second, T0.minusSeconds(20));
            return ActiveStreamStatus.INACTIVE;
        };
        ReconciliationRun run = start();

        run.step();

        assertThat(askedSessions).containsExactly(first);
        assertThat(broadcast.getStatus()).isEqualTo(BroadcastStatus.LIVE);
        assertThat(broadcast.getActiveStreamSessionId()).isEqualTo(second);
        assertThat(published).isEmpty();
        assertThat(run.isFinished()).isTrue();
    }

    @Test
    void unavailableIsRetriedWithBackoffAndGivenUpAfterEightFailures() { // BC-T068, BC-D065 (2)(3)
        Broadcast broadcast = live(1L);
        port = (id, session) -> ActiveStreamStatus.UNAVAILABLE;
        ReconciliationRun run = start();

        run.step();
        run.step(); // 백오프 중이라 다시 묻지 않는다
        assertThat(totalLookups()).isOne();

        long[] delays = {5, 10, 20, 40, 80, 160, 300};
        for (long delay : delays) {
            clock.advance(Duration.ofSeconds(delay));
            run.step();
        }

        assertThat(totalLookups()).isEqualTo(8);
        assertThat(run.isFinished()).isTrue(); // 포기: 재시작 전까지 다시 하지 않는다
        assertThat(broadcast.getStatus()).isEqualTo(BroadcastStatus.LIVE); // 조회 불가는 상태 유지(BC-D007)
        clock.advance(Duration.ofHours(1));
        run.step();
        assertThat(totalLookups()).isEqualTo(8);
    }

    @Test
    void lookupExceptionCountsAsFailureWithoutStoppingOthers() { // BC-T068
        live(1L);
        Broadcast second = live(2L);
        port = (id, session) -> {
            if (id == 1L) {
                throw new IllegalStateException("조회 Timeout");
            }
            return ActiveStreamStatus.INACTIVE;
        };
        ReconciliationRun run = start();

        run.step();
        run.step();

        assertThat(second.getStatus()).isEqualTo(BroadcastStatus.INTERRUPTED);
        assertThat(lookups).containsEntry(1L, 1).containsEntry(2L, 1);
        assertThat(run.isFinished()).isFalse();
    }

    @Test
    void nullLookupResultCountsAsFailureWithoutStoppingOthers() { // BC-T068: 포트 계약 위반도 그 방송만 실패
        live(1L);
        Broadcast second = live(2L);
        port = (id, session) -> id == 1L ? null : ActiveStreamStatus.INACTIVE;
        ReconciliationRun run = start();

        run.step();

        assertThat(second.getStatus()).isEqualTo(BroadcastStatus.INTERRUPTED);
        assertThat(run.isFinished()).isFalse();
    }

    @Test
    void failedSnapshotLeavesRunUninitializedAndNextStepRetries() { // BC-T069: 최초 대상 조회 성공 때만 초기화
        live(1L);
        repository.failNextLiveTargetQueries = 1;
        ReconciliationRun run = start();

        assertThatThrownBy(run::step).isInstanceOf(IllegalStateException.class); // 실행기가 로그로 남기고 다음 주기로
        assertThat(run.isFinished()).isFalse();
        assertThat(totalLookups()).isZero();

        run.step();

        assertThat(repository.liveTargetQueries).isEqualTo(2);
        assertThat(lookups).containsEntry(1L, 1);
        assertThat(run.isFinished()).isTrue();
    }

    @Test
    void vanishedTargetIsDroppedWithoutLookup() { // BC-T068: 대상 소멸 시 기록 제거
        Broadcast broadcast = live(1L);
        port = (id, session) -> ActiveStreamStatus.UNAVAILABLE;
        ReconciliationRun run = start();
        run.step();

        broadcast.end(T0); // 다른 경로로 끝남
        clock.advance(Duration.ofSeconds(5));
        run.step();

        assertThat(totalLookups()).isOne();
        assertThat(run.isFinished()).isTrue();
    }

    @Test
    void finishedRunDoesNotTakeNewSnapshot() { // BC-T069: 목록이 비어도 전체 LIVE 스냅샷을 다시 만들지 않음
        ReconciliationRun run = start();
        run.step();
        assertThat(run.isFinished()).isTrue();

        live(1L); // 대사 뒤에 LIVE가 된 방송
        run.step();

        assertThat(repository.liveTargetQueries).isOne();
        assertThat(totalLookups()).isZero();
    }

    @Test
    void atMostOneHundredTargetsAreLookedUpPerStep() { // BC-T069
        for (long id = 1; id <= 101; id++) {
            live(id);
        }
        ReconciliationRun run = start();

        run.step();
        assertThat(totalLookups()).isEqualTo(100);
        assertThat(lookups).doesNotContainKey(101L);

        run.step();
        assertThat(totalLookups()).isEqualTo(101);
        assertThat(run.isFinished()).isTrue();
    }

    @Test
    void conflictIsNotCountedAsFailureAndIsReconsideredNextStep() { // BC-T068
        live(1L);
        port = (id, session) -> ActiveStreamStatus.INACTIVE;
        ReconciliationRun run = service(countingPort, new TransactionOperations() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                throw new ObjectOptimisticLockingFailureException(Broadcast.class, 1L);
            }
        }).start().orElseThrow();

        run.step();
        run.step(); // 백오프 없이 다음 실행에서 다시 판정

        assertThat(totalLookups()).isEqualTo(2);
        assertThat(run.isFinished()).isFalse();
    }

    /** id별 방송을 들고 있는 저장소 대역. LIVE 대상은 현재 세션과 함께 돌려준다. */
    private static final class FakeRepository implements BroadcastRepository {
        final TreeMap<Long, Broadcast> stored = new TreeMap<>();
        int liveTargetQueries;
        int failNextLiveTargetQueries;

        @Override
        public List<ReconcileTarget> findLiveAfter(long afterId, int limit) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<ReconcileTarget> findLiveTargets() {
            liveTargetQueries++;
            if (failNextLiveTargetQueries > 0) {
                failNextLiveTargetQueries--;
                throw new IllegalStateException("DB 일시 오류");
            }
            return live(stored.keySet());
        }

        @Override
        public List<ReconcileTarget> findLiveAmong(Collection<Long> ids) {
            return live(ids);
        }

        private List<ReconcileTarget> live(Collection<Long> ids) {
            return ids.stream().filter(stored::containsKey)
                    .filter(id -> stored.get(id).getStatus() == BroadcastStatus.LIVE)
                    .map(id -> new ReconcileTarget(id, stored.get(id).getActiveStreamSessionId()))
                    .toList();
        }

        @Override
        public Optional<Broadcast> findActiveByStreamPathId(String streamPathId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<Broadcast> findActiveWithSessionsById(Long id) {
            return Optional.ofNullable(stored.get(id));
        }

        @Override
        public List<ExpiryTarget> findExpiredInterrupted(Instant now, ExpiryTarget after, int limit) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<ExpiryTarget> findInterruptedAmong(Collection<Long> ids) {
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
