package com.yhs.livestreaming.streaming;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;

import com.sun.net.httpserver.HttpServer;
import com.yhs.livestreaming.broadcast.app.BroadcastAutoEndService;
import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastTransitionApi;
import com.yhs.livestreaming.broadcast.app.api.PublishAllowance;
import com.yhs.livestreaming.broadcast.app.api.BroadcastTransitionResult;
import com.yhs.livestreaming.streaming.app.PublishSignal;
import com.yhs.livestreaming.streaming.app.PublishSignalResult;
import com.yhs.livestreaming.streaming.app.PublishSignalService;
import com.yhs.livestreaming.streaming.app.StreamReconciliationService;
import com.yhs.livestreaming.streaming.app.StreamSessionRepository;
import com.yhs.livestreaming.streaming.domain.StreamSession;
import com.yhs.livestreaming.streaming.in.StreamReconciliationRunner;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import testsupport.AppIntegrationTest;

/**
 * Streaming 대사를 실제 broadcast·PostgreSQL로 확인한다: ST-T021·ST-T022(신호 보정), ST-T023(장애·복구), ST-T024(남은 송출 차단과
 * 경쟁), ST-T048(남은 LIVE), ST-T053(정지·탈퇴 회원의 송출 차단). MediaMTX Control API는 송출 중인 연결 집합을 가진 스텁 HTTP 서버다.
 */
@SpringBootTest
@AppIntegrationTest
class StreamReconciliationCycleIntegrationTest {

    /** 지금 송출 중인 연결. */
    private static final Set<UUID> PUBLISHING = ConcurrentHashMap.newKeySet();
    private static final List<UUID> KICKED = new CopyOnWriteArrayList<>();
    /** 경로 식별자 → 그 경로의 송출자로 등록된 연결. */
    private static final Map<String, UUID> PATH_PUBLISHERS = new ConcurrentHashMap<>();
    private static volatile boolean down;
    /** kick만 확인할 수 없는 응답(5xx)을 준다. 연결은 그대로 남는다. */
    private static volatile boolean kickDown;
    private static volatile Runnable duringList;
    private static volatile Runnable duringKick;
    private static volatile Runnable duringPathLookup;
    private static final HttpServer MEDIA_SERVER = startMediaServer();

    @DynamicPropertySource
    static void mediaMtx(DynamicPropertyRegistry registry) {
        registry.add("streaming.mediamtx.api-base-url", () -> "http://127.0.0.1:" + MEDIA_SERVER.getAddress().getPort());
    }

    @Autowired
    private StreamReconciliationService reconciliation;
    @Autowired
    private PublishSignalService signals;
    @Autowired
    private BroadcastAutoEndService autoEnd;
    @Autowired
    private BroadcastQueryApi broadcastQueries;
    @MockitoSpyBean
    private BroadcastTransitionApi transitions;
    @Autowired
    private StreamSessionRepository sessions;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ApplicationContext context;

    private long owner;
    private long broadcast;
    /** 동시에 돌리는 작업. 정리 전에 모두 끝났는지 확인한다. */
    private ExecutorService workers;

    @BeforeEach
    void setUp() {
        workers = Executors.newFixedThreadPool(2);
        owner = jdbc.queryForObject("INSERT INTO members (username, password_hash, email, email_verified, nickname, role, "
                + "account_type, account_status, created_at, updated_at) VALUES ('owner01', 'x', 'owner@example.com', "
                + "true, '방송자', 'USER', 'LOCAL', 'ACTIVE', now(), now()) RETURNING id", Long.class);
        broadcast = jdbc.queryForObject("INSERT INTO broadcasts (owner_id, title, stream_path_id, status, version, "
                + "created_at, updated_at) VALUES (?, '제목', ?, 'READY', 0, now(), now()) RETURNING id", Long.class,
                owner, UUID.randomUUID().toString().replace("-", ""));
    }

    @AfterEach
    void cleanUp() throws InterruptedException {
        // 시간 초과로 테스트가 끝나도 대사·신호 작업이 공유 스파이·DB를 쓰는 동안에는 정리하지 않는다
        workers.shutdownNow();
        assertThat(workers.awaitTermination(60, TimeUnit.SECONDS)).as("동시 작업 종료").isTrue();
        reset(transitions);
        PUBLISHING.clear();
        PATH_PUBLISHERS.clear();
        KICKED.clear();
        down = false;
        kickDown = false;
        duringList = () -> { };
        duringKick = () -> { };
        duringPathLookup = () -> { };
        jdbc.update("DELETE FROM stream_sessions");
        jdbc.update("DELETE FROM broadcast_stream_sessions");
        jdbc.update("DELETE FROM broadcasts");
        jdbc.update("DELETE FROM members");
    }

    @AfterAll
    static void stopMediaServer() {
        MEDIA_SERVER.stop(0);
    }

    @Test
    void automaticRunIsOffInTests() {
        assertThat(context.getBeansOfType(StreamReconciliationRunner.class)).isEmpty();
    }

    // ---- 신호 보정 (ST-T021·ST-T022) ----

    @Test
    void lostStartSignalIsRecovered() {
        Publish publish = connecting();

        reconciliation.reconcile();

        assertThat(status(publish)).isEqualTo("ACTIVE");
        assertThat(broadcastStatus()).isEqualTo("LIVE");
        assertThat(KICKED).isEmpty();
    }

    /** 연결만 성립하고 경로의 송출자로 등록되지 않은 송출은 LIVE로 만들지 않는다(ST-D044). */
    @Test
    void connectionNotYetPublishingThePathDoesNotStartTheBroadcast() {
        Publish publish = connecting();
        PATH_PUBLISHERS.clear();

        reconciliation.reconcile();

        assertThat(status(publish)).isEqualTo("CONNECTING");
        assertThat(broadcastStatus()).isEqualTo("READY");
        assertThat(KICKED).isEmpty();
    }

    @Test
    void lostDisconnectSignalIsRecovered() {
        Publish publish = live();
        PUBLISHING.clear(); // MediaMTX 재시작

        reconciliation.reconcile();

        assertThat(status(publish)).isEqualTo("CLOSED");
        assertThat(broadcastStatus()).isEqualTo("INTERRUPTED");
    }

    /** 끊김 신호 유실로 방송은 INTERRUPTED, 세션은 ACTIVE로 남은 경우. */
    @Test
    void activeSessionOfInterruptedBroadcastIsClosed() {
        Publish publish = live();
        transitions.interrupt(broadcast, publish.session());
        PUBLISHING.clear();

        reconciliation.reconcile();

        assertThat(status(publish)).isEqualTo("CLOSED");
        assertThat(broadcastStatus()).isEqualTo("INTERRUPTED");
    }

    @RepeatedTest(5)
    void reconciliationAndRealSignalTogetherReachTheSameResult() throws Exception {
        Publish publish = connecting();
        together(reconciliation::reconcile, () -> signal("available", publish));
        assertThat(status(publish)).isEqualTo("ACTIVE");
        assertThat(broadcastStatus()).isEqualTo("LIVE");

        PUBLISHING.clear();
        together(reconciliation::reconcile, () -> signal("unavailable", publish));
        assertThat(status(publish)).isEqualTo("CLOSED");
        assertThat(broadcastStatus()).isEqualTo("INTERRUPTED");
    }

    // ---- 송출 확인과 끊김의 경쟁 (ST-T010·ST-T022, ST-D025) ----

    /** 경로의 송출자를 조회하는 동안 끊김이 커밋됐다. 그 뒤 다시 읽은 세션이 끝났으므로 송출 확인을 부르지 않는다. */
    @Test
    void disconnectCommittedAfterSessionWasReadDoesNotStartTheBroadcast() {
        Publish publish = connecting();
        duringPathLookup = () -> signal("unavailable", publish);

        reconciliation.reconcile();

        verify(transitions, never()).confirmPublish(anyLong(), anyLong(), any());
        assertThat(status(publish)).isEqualTo("FAILED");
        assertThat(broadcastStatus()).isEqualTo("READY");
    }

    /** 송출 확인을 부르기로 정한 뒤 끊김이 커밋됐다(송출 확인 커밋의 앞·뒤). 보상이 LIVE를 되돌린다. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void disconnectCommittedAroundConfirmIsCompensated(boolean afterConfirm) {
        Publish publish = connecting();
        doAnswer(call -> {
            if (!afterConfirm) {
                signal("unavailable", publish);
            }
            Object result = call.callRealMethod();
            if (afterConfirm) {
                signal("unavailable", publish);
            }
            return result;
        }).when(transitions).confirmPublish(anyLong(), anyLong(), any());

        reconciliation.reconcile();

        assertThat(status(publish)).isEqualTo("FAILED");
        assertThat(broadcastStatus()).isEqualTo("INTERRUPTED");
        assertThat(KICKED).containsExactly(publish.connection());
    }

    @RepeatedTest(10)
    void reconciliationAndDisconnectTogetherNeverLeaveLive() throws Exception {
        Publish publish = connecting();
        CyclicBarrier barrier = new CyclicBarrier(2);
        AtomicReference<PublishSignalResult> last = new AtomicReference<>();
        CompletableFuture.allOf(race(barrier, reconciliation::reconcile), race(barrier, () -> {
            // Hook처럼 RETRY일 때만 최대 10번 보낸다(ST-D026). 간격만 줄였다
            for (int sent = 0; sent < 10 && !Thread.currentThread().isInterrupted(); sent++) {
                last.set(signal("unavailable", publish));
                if (last.get() != PublishSignalResult.RETRY) {
                    return;
                }
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20));
            }
        })).get(30, TimeUnit.SECONDS);

        assertThat(last.get()).isEqualTo(PublishSignalResult.HANDLED);
        assertThat(status(publish)).isIn("FAILED", "CLOSED");
        assertThat(broadcastStatus()).isIn("READY", "INTERRUPTED");
    }

    // ---- 장애·복구 (ST-T023) ----

    @Test
    void outageChangesNothingButExpiresUnusedSessionsAndRecoversLater() {
        Publish publish = live();
        long other = jdbc.queryForObject("INSERT INTO broadcasts (owner_id, title, stream_path_id, status, version, "
                + "created_at, updated_at) VALUES (?, '둘째', ?, 'READY', 0, now(), now()) RETURNING id", Long.class,
                owner, UUID.randomUUID().toString().replace("-", ""));
        StreamSession expired = StreamSession.prepare(UUID.randomUUID(), other, owner, hash(),
                Instant.now().minusSeconds(1));
        sessions.saveAndFlush(expired);
        PUBLISHING.clear();
        down = true;

        reconciliation.reconcile();

        assertThat(status(publish)).isEqualTo("ACTIVE");
        assertThat(broadcastStatus()).isEqualTo("LIVE");
        assertThat(status(new Publish(expired.getId(), null))).isEqualTo("FAILED");

        down = false;
        reconciliation.reconcile();
        assertThat(status(publish)).isEqualTo("CLOSED");
        assertThat(broadcastStatus()).isEqualTo("INTERRUPTED");
    }

    // ---- 끝난 세션으로 남은 LIVE (ST-T048) ----

    @Test
    void liveLeftByFailedInterruptIsRecoveredByLaterCycle() {
        Publish publish = live();
        PUBLISHING.clear();
        doReturn(BroadcastTransitionResult.CONFLICT).doReturn(BroadcastTransitionResult.CONFLICT).doCallRealMethod()
                .when(transitions).interrupt(anyLong(), any());
        assertThat(signal("unavailable", publish)).isEqualTo(PublishSignalResult.RETRY);
        assertThat(status(publish)).isEqualTo("CLOSED");

        reconciliation.reconcile(); // 다시 실패
        assertThat(broadcastStatus()).isEqualTo("LIVE");

        reconciliation.reconcile();
        assertThat(broadcastStatus()).isEqualTo("INTERRUPTED");
    }

    @Test
    void liveOfNewSessionIsNotInterruptedByTheOldOne() {
        Publish old = live();
        signal("unavailable", old);
        Publish current = live();

        reconciliation.reconcile();

        assertThat(broadcastStatus()).isEqualTo("LIVE");
        assertThat(status(current)).isEqualTo("ACTIVE");
    }

    // ---- 남은 송출 차단 (ST-T024) ----

    @Test
    void publisherLeftAfterAutomaticEndIsKicked() {
        Publish publish = live();
        transitions.interrupt(broadcast, publish.session());
        jdbc.update("UPDATE broadcasts SET started_at = now() - interval '1 hour', interrupted_at = now() - interval "
                + "'200 seconds', reconnect_deadline_at = now() - interval '20 seconds' WHERE id = ?", broadcast);
        jdbc.update("UPDATE broadcast_stream_sessions SET used_at = now() - interval '1 hour'"); // 종료 시각(마감)보다 앞
        autoEnd.runOnce();
        assertThat(broadcastStatus()).isEqualTo("ENDED");

        reconciliation.reconcile();

        assertThat(KICKED).containsExactly(publish.connection());
        assertThat(status(publish)).isEqualTo("CLOSED");
        assertThat(broadcastStatus()).isEqualTo("ENDED");
    }

    @Test
    void publisherOfDeletedBroadcastIsKicked() {
        Publish publish = connecting();
        jdbc.update("UPDATE broadcasts SET deleted_at = now() WHERE id = ?", broadcast);

        reconciliation.reconcile();

        assertThat(KICKED).containsExactly(publish.connection());
        assertThat(status(publish)).isEqualTo("CLOSED");
    }

    @Test
    void publisherOfEndedSessionAndUnknownPublisherAreKicked() {
        Publish old = live();
        signal("unavailable", old);
        PUBLISHING.add(old.connection());
        Publish current = live();
        UUID unknown = UUID.randomUUID();
        PUBLISHING.add(unknown);

        reconciliation.reconcile();

        assertThat(KICKED).containsExactlyInAnyOrder(old.connection(), unknown);
        assertThat(status(current)).isEqualTo("ACTIVE");
    }

    /** 목록을 읽는 동안 인증이 커밋되고 연결이 성립한 송출. 목록을 먼저, DB를 나중에 읽으므로 DB에 있다. */
    @Test
    void publisherAuthorizedWhileListIsReadIsNotKicked() {
        Publish[] started = new Publish[1];
        duringList = () -> {
            started[0] = connecting();
            duringList = () -> { };
        };

        reconciliation.reconcile();

        assertThat(KICKED).isEmpty();
        assertThat(status(started[0])).isEqualTo("CONNECTING");
    }

    /** 신호 보정이 먼저 읽은 세션이 그 뒤 끝났다. 차단 단계는 앞서 읽은 상태가 아니라 지금 상태로 판단한다. */
    @Test
    void publisherWhoseSessionEndedDuringTheCycleIsKicked() {
        Publish publish = live();
        duringList = () -> signal("unavailable", publish);

        reconciliation.reconcile();

        assertThat(status(publish)).isEqualTo("CLOSED");
        assertThat(KICKED).containsExactly(publish.connection());
    }

    @Test
    void publisherStartedWhileOldOneIsKickedSurvives() {
        Publish old = live();
        signal("unavailable", old);
        PUBLISHING.add(old.connection());
        Publish[] started = new Publish[1];
        duringKick = () -> {
            started[0] = connecting();
            duringKick = () -> { };
        };

        reconciliation.reconcile();
        assertThat(KICKED).containsExactly(old.connection());

        reconciliation.reconcile();
        assertThat(KICKED).containsExactly(old.connection());
        assertThat(status(started[0])).isEqualTo("ACTIVE");
        assertThat(broadcastStatus()).isEqualTo("LIVE");
    }

    // ---- 정지·탈퇴 회원의 송출 차단 (ST-T053, ST-D050) ----

    @ParameterizedTest
    @ValueSource(strings = {"DISABLED", "WITHDRAWN"})
    void liveOfInactiveMemberIsKickedAndInterrupted(String accountStatus) {
        Publish publish = live();
        deactivate(accountStatus);

        Instant before = Instant.now();
        reconciliation.reconcile();

        assertThat(KICKED).containsExactly(publish.connection());
        assertThat(status(publish)).isEqualTo("CLOSED");
        assertThat(broadcastStatus()).isEqualTo("INTERRUPTED");
        Instant interruptedAt = time("interrupted_at");
        assertThat(interruptedAt).isAfterOrEqualTo(before.truncatedTo(java.time.temporal.ChronoUnit.MILLIS));
        assertThat(Duration.between(interruptedAt, time("reconnect_deadline_at"))).isEqualTo(Duration.ofSeconds(180));
    }

    @Test
    void connectingPublisherOfInactiveMemberFailsAndBroadcastStaysReady() {
        Publish publish = connecting();
        PATH_PUBLISHERS.clear(); // 신호 보정이 먼저 송출 확인하지 않게 한다
        deactivate("DISABLED");

        reconciliation.reconcile();

        assertThat(KICKED).containsExactly(publish.connection());
        assertThat(status(publish)).isEqualTo("FAILED");
        assertThat(broadcastStatus()).isEqualTo("READY");
    }

    @Test
    void reconnectingPublisherOfInactiveMemberFailsAndDeadlineIsKept() {
        Publish old = live();
        PUBLISHING.remove(old.connection()); // 끊긴 연결은 MediaMTX에 없다
        signal("unavailable", old);
        Instant deadline = time("reconnect_deadline_at");
        Publish reconnecting = connecting();
        PATH_PUBLISHERS.clear();
        deactivate("DISABLED");

        reconciliation.reconcile();

        assertThat(KICKED).containsExactly(reconnecting.connection());
        assertThat(status(reconnecting)).isEqualTo("FAILED");
        assertThat(broadcastStatus()).isEqualTo("INTERRUPTED");
        assertThat(time("reconnect_deadline_at")).isEqualTo(deadline);
    }

    @Test
    void publisherOfActiveMemberIsNotKicked() {
        Publish publish = live();

        reconciliation.reconcile();

        assertThat(KICKED).isEmpty();
        assertThat(status(publish)).isEqualTo("ACTIVE");
        assertThat(broadcastStatus()).isEqualTo("LIVE");
    }

    @Test
    void unconfirmedKickChangesNothingAndIsRetriedNextCycle() {
        Publish publish = live();
        deactivate("DISABLED");
        kickDown = true;

        reconciliation.reconcile();
        assertThat(KICKED).containsExactly(publish.connection());
        assertThat(status(publish)).isEqualTo("ACTIVE");
        assertThat(broadcastStatus()).isEqualTo("LIVE");

        kickDown = false;
        reconciliation.reconcile();
        assertThat(status(publish)).isEqualTo("CLOSED");
        assertThat(broadcastStatus()).isEqualTo("INTERRUPTED");
    }

    @Test
    void mediaServerOutageChangesNothingAndInactivePublisherIsKickedAfterRecovery() {
        Publish publish = live();
        deactivate("DISABLED");
        down = true;

        reconciliation.reconcile();
        assertThat(status(publish)).isEqualTo("ACTIVE");
        assertThat(broadcastStatus()).isEqualTo("LIVE");

        down = false;
        reconciliation.reconcile();
        assertThat(KICKED).containsExactly(publish.connection());
        assertThat(status(publish)).isEqualTo("CLOSED");
        assertThat(broadcastStatus()).isEqualTo("INTERRUPTED");
    }

    /** 직접 처리 뒤 늦게 온 끊김 Hook은 마감을 늘리지 않는다. */
    @Test
    void lateDisconnectHookAfterTheKickDoesNotExtendTheDeadline() {
        Publish publish = live();
        deactivate("DISABLED");
        reconciliation.reconcile();
        Instant deadline = time("reconnect_deadline_at");

        assertThat(signal("unavailable", publish)).isEqualTo(PublishSignalResult.HANDLED);

        assertThat(status(publish)).isEqualTo("CLOSED");
        assertThat(broadcastStatus()).isEqualTo("INTERRUPTED");
        assertThat(time("reconnect_deadline_at")).isEqualTo(deadline);
    }

    /** kick 응답 전에 끊김 Hook이 먼저 처리됐다. 직접 처리는 마감을 늘리지 않는다. */
    @Test
    void disconnectHookBeforeTheKickAnswerDoesNotExtendTheDeadline() {
        Publish publish = live();
        deactivate("DISABLED");
        Instant[] deadline = new Instant[1];
        duringKick = () -> {
            signal("unavailable", publish);
            deadline[0] = time("reconnect_deadline_at");
        };

        reconciliation.reconcile();

        assertThat(status(publish)).isEqualTo("CLOSED");
        assertThat(broadcastStatus()).isEqualTo("INTERRUPTED");
        assertThat(deadline[0]).isNotNull();
        assertThat(time("reconnect_deadline_at")).isEqualTo(deadline[0]);
    }

    /**
     * 송출 허용을 조회한 뒤 kick 전에 정지가 풀리고 송출이 새 세션으로 바뀌었다. kick은 옛 연결만 끊고 직접 처리는 새 세션의
     * LIVE를 건드리지 않는다.
     */
    @Test
    void newSessionStartedBeforeTheKickIsNotTouched() {
        Publish old = live();
        deactivate("DISABLED");
        Publish[] current = new Publish[1];
        duringKick = () -> {
            jdbc.update("UPDATE members SET account_status = 'ACTIVE' WHERE id = ?", owner);
            signal("unavailable", old);
            current[0] = connecting();
            signal("available", current[0]);
            duringKick = () -> { };
        };

        reconciliation.reconcile();

        assertThat(KICKED).containsExactly(old.connection());
        assertThat(status(current[0])).isEqualTo("ACTIVE");
        assertThat(broadcastStatus()).isEqualTo("LIVE");
        assertThat(jdbc.queryForObject("SELECT active_stream_session_id FROM broadcasts WHERE id = ?", UUID.class,
                broadcast)).isEqualTo(current[0].session());
    }

    /** 비ACTIVE가 이어지면 재연결은 허용되지 않고, 마감이 지나면 자동 종료가 방송을 끝낸다. */
    @Test
    void broadcastOfStillInactiveMemberIsNotReconnectedAndEndsAfterTheDeadline() {
        live();
        deactivate("DISABLED");
        reconciliation.reconcile();
        assertThat(broadcastStatus()).isEqualTo("INTERRUPTED");
        assertThat(broadcastQueries.checkPublishAllowance(broadcast, owner)).isEqualTo(PublishAllowance.MEMBER_INACTIVE);

        jdbc.update("UPDATE broadcasts SET started_at = now() - interval '1 hour', interrupted_at = now() - interval "
                + "'200 seconds', reconnect_deadline_at = now() - interval '20 seconds' WHERE id = ?", broadcast);
        jdbc.update("UPDATE broadcast_stream_sessions SET used_at = now() - interval '1 hour'");
        autoEnd.runOnce();

        assertThat(broadcastStatus()).isEqualTo("ENDED");
    }

    /**
     * 한계(ST-D050 (5)): 조회 뒤 kick 전에 정지가 풀려도 송출은 끊긴다. 방송은 INTERRUPTED이고, 재연결 조건을 충족하면 마감 전에
     * 재연결로 복구할 수 있다.
     */
    @Test
    void suspensionLiftedAfterTheLookupStillKicksButReconnectIsAllowed() {
        Publish publish = live();
        deactivate("DISABLED");
        duringKick = () -> jdbc.update("UPDATE members SET account_status = 'ACTIVE' WHERE id = ?", owner);

        reconciliation.reconcile();

        assertThat(KICKED).containsExactly(publish.connection());
        assertThat(status(publish)).isEqualTo("CLOSED");
        assertThat(broadcastStatus()).isEqualTo("INTERRUPTED");
        assertThat(broadcastQueries.checkPublishAllowance(broadcast, owner)).isEqualTo(PublishAllowance.ALLOWED);
    }

    // ---- 지원 ----

    private record Publish(UUID session, UUID connection) {
    }

    /** 인증을 통과해 MediaMTX에서 송출 중이지만 시작 신호는 아직 처리되지 않은 송출. */
    private Publish connecting() {
        Publish publish = new Publish(UUID.randomUUID(), UUID.randomUUID());
        StreamSession session = StreamSession.prepare(publish.session(), broadcast, owner, hash(),
                Instant.now().plusSeconds(300));
        session.markConnecting(publish.connection().toString());
        sessions.saveAndFlush(session);
        PUBLISHING.add(publish.connection());
        PATH_PUBLISHERS.put(pathId(), publish.connection());
        return publish;
    }

    private Publish live() {
        Publish publish = connecting();
        assertThat(signal("available", publish)).isEqualTo(PublishSignalResult.HANDLED);
        assertThat(broadcastStatus()).isEqualTo("LIVE");
        return publish;
    }

    private static String hash() {
        return (UUID.randomUUID().toString() + UUID.randomUUID()).replace("-", "");
    }

    private PublishSignalResult signal(String event, Publish publish) {
        return signals.handle(new PublishSignal(event, "webRTCSession", publish.connection().toString(), "live/" + pathId()));
    }

    private String pathId() {
        return jdbc.queryForObject("SELECT stream_path_id FROM broadcasts WHERE id = ?", String.class, broadcast);
    }

    /** 두 일을 동시에 하고, 겹쳐서 남은 일은 다음 주기가 이어서 한다. */
    private void together(Runnable reconcile, Runnable signal) throws Exception {
        CyclicBarrier barrier = new CyclicBarrier(2);
        CompletableFuture<?>[] both = {race(barrier, reconcile), race(barrier, signal)};
        CompletableFuture.allOf(both).get(30, TimeUnit.SECONDS);
        reconcile.run();
    }

    private CompletableFuture<Void> race(CyclicBarrier barrier, Runnable work) {
        return CompletableFuture.runAsync(() -> {
            try {
                barrier.await(10, TimeUnit.SECONDS);
            } catch (Exception ex) {
                throw new IllegalStateException(ex);
            }
            work.run();
        }, workers);
    }

    private String status(Publish publish) {
        return jdbc.queryForObject("SELECT status FROM stream_sessions WHERE id = ?", String.class, publish.session());
    }

    private void deactivate(String accountStatus) {
        if ("WITHDRAWN".equals(accountStatus)) {
            jdbc.update("UPDATE members SET account_status = 'WITHDRAWN', username = NULL, password_hash = NULL "
                    + "WHERE id = ?", owner);
        } else {
            jdbc.update("UPDATE members SET account_status = ? WHERE id = ?", accountStatus, owner);
        }
    }

    private Instant time(String column) {
        Timestamp value = jdbc.queryForObject("SELECT " + column + " FROM broadcasts WHERE id = ?", Timestamp.class,
                broadcast);
        return value == null ? null : value.toInstant();
    }

    private String broadcastStatus() {
        return jdbc.queryForObject("SELECT status FROM broadcasts WHERE id = ?", String.class, broadcast);
    }

    private static HttpServer startMediaServer() {
        duringList = () -> { };
        duringKick = () -> { };
        duringPathLookup = () -> { };
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/v3/webrtc/sessions/list", exchange -> {
                duringList.run();
                String items = PUBLISHING.stream().map(StreamReconciliationCycleIntegrationTest::json)
                        .collect(Collectors.joining(","));
                write(exchange, 200, "{\"itemCount\":" + PUBLISHING.size() + ",\"pageCount\":1,\"items\":[" + items + "]}");
            });
            server.createContext("/v3/webrtc/sessions/get/", exchange -> {
                UUID id = idOf(exchange.getRequestURI().getPath());
                write(exchange, PUBLISHING.contains(id) ? 200 : 404, PUBLISHING.contains(id) ? json(id) : NOT_FOUND);
            });
            server.createContext("/v3/paths/get/live/", exchange -> {
                duringPathLookup.run();
                String path = exchange.getRequestURI().getPath();
                UUID id = PATH_PUBLISHERS.get(path.substring(path.lastIndexOf('/') + 1));
                write(exchange, id == null ? 404 : 200, id == null ? "{\"status\":\"error\",\"error\":\"path not found\"}"
                        : "{\"ready\":true,\"source\":{\"type\":\"webRTCSession\",\"id\":\"" + id + "\"}}");
            });
            server.createContext("/v3/webrtc/sessions/kick/", exchange -> {
                UUID id = idOf(exchange.getRequestURI().getPath());
                if (kickDown) {
                    KICKED.add(id);
                    write(exchange, 500, "{\"status\":\"error\",\"error\":\"boom\"}");
                } else if (PUBLISHING.remove(id)) {
                    KICKED.add(id);
                    duringKick.run();
                    write(exchange, 200, "{\"status\":\"ok\"}");
                } else {
                    write(exchange, 404, NOT_FOUND);
                }
            });
            server.start();
            return server;
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private static final String NOT_FOUND = "{\"status\":\"error\",\"error\":\"session not found\"}";

    private static UUID idOf(String path) {
        return UUID.fromString(path.substring(path.lastIndexOf('/') + 1));
    }

    private static String json(UUID id) {
        return "{\"id\":\"" + id + "\",\"state\":\"publish\",\"peerConnectionEstablished\":true}";
    }

    private static void write(com.sun.net.httpserver.HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = (down ? "{\"status\":\"error\",\"error\":\"boom\"}" : body).getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(down ? 500 : status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
        exchange.close();
    }
}
