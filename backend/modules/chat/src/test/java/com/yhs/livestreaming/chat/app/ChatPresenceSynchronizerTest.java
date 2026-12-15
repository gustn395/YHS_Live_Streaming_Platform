package com.yhs.livestreaming.chat.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import com.yhs.livestreaming.chat.app.ChatPresenceTracker.Connection;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * CH-T027(반영 몫): 작업 스레드 하나가 쓰는 시점의 로컬 상태를 저장소에 쓴다. 신호는 합쳐지고 예약 작업은 최대 하나이며, 쓰는 중에 온
 * 변경은 다음 작업이 반영한다(CH-D046 (1)·(2), CH-D047 (4), CH-D048).
 */
@Timeout(30)
class ChatPresenceSynchronizerTest {

    private final ChatPresenceTracker tracker = new ChatPresenceTracker();
    private final BroadcastQueryApi broadcasts = mock(BroadcastQueryApi.class);
    private final FakeStore store = new FakeStore();
    private final ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(1);
    private ChatPresenceSynchronizer synchronizer;

    @BeforeEach
    void setUp() {
        given(broadcasts.findStatus(anyLong())).willReturn(Optional.of(mock(BroadcastStatusView.class)));
        synchronizer = new ChatPresenceSynchronizer(tracker, store, broadcasts, executor, Duration.ofMillis(20));
    }

    @AfterEach
    void tearDown() {
        store.release.countDown();
        synchronizer.stop();
    }

    /** 쓴 결과를 기억하는 저장소. 첫 쓰기를 멈추거나 실패시킬 수 있다. */
    private static final class FakeStore implements ChatPresenceStore {
        final Map<Long, Set<String>> saved = new ConcurrentHashMap<>();
        final List<Long> attempts = new CopyOnWriteArrayList<>();
        final CountDownLatch blocked = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final AtomicInteger finished = new AtomicInteger();
        volatile boolean blockFirst;
        volatile RuntimeException failure;

        @Override
        public void replace(long broadcastId, Collection<String> connectionIds) {
            attempts.add(broadcastId);
            try {
                if (blockFirst) {
                    blockFirst = false;
                    blocked.countDown();
                    try {
                        release.await();
                    } catch (InterruptedException ex) {
                        throw new IllegalStateException(ex);
                    }
                }
                if (failure != null) {
                    throw failure;
                }
                saved.put(broadcastId, Set.copyOf(connectionIds));
            } finally {
                finished.incrementAndGet();
            }
        }

        @Override
        public long count(long broadcastId) {
            throw new UnsupportedOperationException();
        }
    }

    private Connection connect(String id, long broadcastId) {
        Connection connection = new Connection(id);
        tracker.subscribed(connection, "s-" + broadcastId, broadcastId, (broadcast, subscription) -> true)
                .forEach(synchronizer::markChanged);
        return connection;
    }

    private void end(Connection connection) {
        tracker.ended(connection).forEach(synchronizer::markChanged);
    }

    private static void until(String what, BooleanSupplier condition) throws InterruptedException {
        Instant limit = Instant.now().plusSeconds(5);
        while (!condition.getAsBoolean()) {
            assertThat(Instant.now()).as(what).isBefore(limit);
            Thread.sleep(5);
        }
    }

    /** 진행 중이던 회차가 끝났고 예약된 회차도 없다. 하나뿐인 작업 스레드에서 확인하므로 꺼내는 중인 작업을 놓치지 않는다. */
    private void idle() throws InterruptedException {
        until("작업이 남지 않음", () -> {
            try {
                return executor.submit(() -> executor.getQueue().isEmpty()).get(5, TimeUnit.SECONDS);
            } catch (Exception ex) {
                throw new IllegalStateException(ex);
            }
        });
    }

    @Test
    void changeIsWrittenWithoutWaitingForRefresh() throws Exception {
        Connection connection = connect("c-1", 10);
        until("등록 반영", () -> Set.of("c-1").equals(store.saved.get(10L)));

        end(connection);
        until("제거 반영", () -> Set.of().equals(store.saved.get(10L)));
    }

    @Test
    void connectionEndedDuringAWriteIsCorrectedByTheNextWrite() throws Exception {
        store.blockFirst = true;
        Connection leaving = connect("leaving", 10);
        assertThat(store.blocked.await(5, TimeUnit.SECONDS)).isTrue(); // 옛 스냅샷({leaving})을 쓰는 중이다

        end(leaving);
        connect("joined", 10);
        store.release.countDown();

        until("현재 상태로 보정", () -> Set.of("joined").equals(store.saved.get(10L)));
        idle();
        assertThat(store.saved.get(10L)).containsExactly("joined");
        assertThat(store.attempts).hasSize(2);
    }

    @Test
    void refreshRequestedDuringAWriteIsNotLost() throws Exception {
        store.blockFirst = true;
        connect("c-1", 10);
        assertThat(store.blocked.await(5, TimeUnit.SECONDS)).isTrue();

        synchronizer.requestRefresh();
        store.release.countDown();

        until("갱신 실행", () -> store.attempts.size() >= 2);
        verify(broadcasts, times(1)).findStatus(10);
    }

    @Test
    void signalsDuringASlowWriteCollapseIntoOneTask() throws Exception {
        store.blockFirst = true;
        connect("c-0", 10);
        assertThat(store.blocked.await(5, TimeUnit.SECONDS)).isTrue();

        for (int i = 1; i <= 1_000; i++) {
            connect("c-" + i, 10);
            synchronizer.requestRefresh();
            assertThat(executor.getQueue().size()).isLessThanOrEqualTo(1);
        }
        store.release.countDown();

        until("모두 반영", () -> store.saved.getOrDefault(10L, Set.of()).size() == 1_001);
        idle();
        assertThat(store.attempts).hasSize(2);
        verify(broadcasts, times(1)).findStatus(10); // 갱신도 한 번으로 합쳐졌다
    }

    @Test
    void callersNeverWaitForTheStore() throws Exception {
        store.blockFirst = true;
        connect("c-1", 10);
        assertThat(store.blocked.await(5, TimeUnit.SECONDS)).isTrue();

        // 저장소가 멈춰 있어도 이 스레드에서 등록·종료·신호가 끝난다. 막히면 @Timeout으로 실패한다
        end(connect("c-2", 10));
        synchronizer.requestRefresh();

        assertThat(store.release.getCount()).isOne();
    }

    @Test
    void refreshChecksEachTrackedBroadcastOnceBeforeWriting() throws Exception {
        connect("c-1", 10);
        connect("c-2", 10);
        connect("c-3", 11);
        until("등록 반영", () -> store.saved.size() == 2);
        idle();
        store.attempts.clear();
        given(broadcasts.findStatus(anyLong())).willAnswer(call -> {
            assertThat(store.attempts).as("존재 확인이 Redis 갱신보다 먼저다").isEmpty();
            return Optional.of(mock(BroadcastStatusView.class));
        });

        synchronizer.requestRefresh();

        until("갱신", () -> store.attempts.size() == 2);
        verify(broadcasts, times(1)).findStatus(10);
        verify(broadcasts, times(1)).findStatus(11);
    }

    @Test
    void broadcastMissingAtRefreshIsRemovedNotExtended() throws Exception { // 삭제 이벤트가 유실된 경우
        connect("c-1", 10);
        connect("c-2", 11);
        until("등록 반영", () -> store.saved.size() == 2);
        given(broadcasts.findStatus(10)).willReturn(Optional.empty());

        synchronizer.requestRefresh();

        until("기록 제거", () -> store.saved.get(10L).isEmpty());
        idle();
        assertThat(tracker.broadcasts()).containsExactly(11L);
        assertThat(store.saved.get(11L)).containsExactly("c-2");

        synchronizer.requestRefresh();
        idle();
        verify(broadcasts, times(1)).findStatus(10); // 더 확인하지도 갱신하지도 않는다
    }

    @Test
    void failedExistenceCheckKeepsRefreshingAndStopsFurtherChecks() throws Exception {
        connect("c-1", 10);
        connect("c-2", 11);
        until("등록 반영", () -> store.saved.size() == 2);
        idle();
        store.attempts.clear();
        given(broadcasts.findStatus(anyLong())).willThrow(new IllegalStateException("db down"));

        synchronizer.requestRefresh();

        until("갱신 유지", () -> store.attempts.containsAll(List.of(10L, 11L)));
        assertThat(tracker.broadcasts()).containsExactlyInAnyOrder(10L, 11L);
        verify(broadcasts, times(1)).findStatus(anyLong()); // DB가 느릴 때 방송 수만큼 기다리지 않는다
    }

    @Test
    void existenceCheckDoesNotHoldLocalStateLocks() throws Exception {
        connect("c-1", 10);
        until("등록 반영", () -> store.saved.containsKey(10L));
        CountDownLatch checking = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        given(broadcasts.findStatus(10)).willAnswer(call -> {
            checking.countDown();
            release.await();
            return Optional.of(mock(BroadcastStatusView.class));
        });
        synchronizer.requestRefresh();
        assertThat(checking.await(5, TimeUnit.SECONDS)).isTrue();

        end(connect("c-2", 10)); // DB 조회가 멈춰 있어도 끝난다. 막히면 @Timeout으로 실패한다
        connect("c-3", 10);
        release.countDown();

        until("조회 중의 변경 반영", () -> Set.of("c-1", "c-3").equals(store.saved.get(10L)));
    }

    @Test
    void firstStoreFailureAbortsTheRoundAndTheNextRefreshRestoresEverything() throws Exception {
        store.failure = new ChatPresenceUnavailableException("down");
        store.blockFirst = true;
        connect("c-1", 10);
        assertThat(store.blocked.await(5, TimeUnit.SECONDS)).isTrue();
        connect("c-2", 11);
        connect("c-3", 12);
        store.release.countDown();
        until("두 회차의 쓰기가 실패로 끝남", () -> store.finished.get() >= 2);
        idle(); // 실패한 회차가 끝난 뒤에만 장애를 푼다
        assertThat(store.attempts).hasSize(2); // 회차마다 한 번만 시도하고 남은 방송은 버린다

        store.failure = null;
        synchronizer.requestRefresh();

        until("전체 복구", () -> store.saved.size() == 3);
        assertThat(store.saved).containsEntry(10L, Set.of("c-1")).containsEntry(11L, Set.of("c-2"))
                .containsEntry(12L, Set.of("c-3"));
    }

    @Test
    void unexpectedFailureDoesNotStopLaterWrites() throws Exception {
        store.failure = new IllegalArgumentException("bug");
        connect("c-1", 10);
        until("실패로 끝남", () -> store.finished.get() == 1);
        idle();
        store.failure = null;

        connect("c-2", 10);

        until("다음 작업 실행", () -> Set.of("c-1", "c-2").equals(store.saved.get(10L)));
    }

    @Test
    void mergeIntervalNeverExceedsTheRefreshInterval() {
        assertThat(ChatPresenceSynchronizer.mergeInterval(Duration.ofSeconds(20))).isEqualTo(Duration.ofSeconds(1));
        assertThat(ChatPresenceSynchronizer.mergeInterval(Duration.ofSeconds(1))).isEqualTo(Duration.ofSeconds(1));
        assertThat(ChatPresenceSynchronizer.mergeInterval(Duration.ofMillis(300))).isEqualTo(Duration.ofMillis(300));
        assertThat(ChatPresenceSynchronizer.mergeInterval(Duration.ofMillis(1))).isEqualTo(Duration.ofMillis(1));
    }

    @Test
    void signalsAfterStopAreIgnored() {
        synchronizer.stop();

        connect("c-1", 10);
        synchronizer.requestRefresh();

        assertThat(store.attempts).isEmpty();
        assertThat(executor.isShutdown()).isTrue();
    }
}
