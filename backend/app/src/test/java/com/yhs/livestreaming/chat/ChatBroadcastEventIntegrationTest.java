package com.yhs.livestreaming.chat;

import static com.yhs.livestreaming.chat.ChatSendFixtures.assertChatMessage;
import static com.yhs.livestreaming.chat.ChatSendFixtures.assertDeletedNotice;
import static com.yhs.livestreaming.chat.ChatSendFixtures.assertNothing;
import static com.yhs.livestreaming.chat.ChatSendFixtures.assertPersonalError;
import static com.yhs.livestreaming.chat.ChatSendFixtures.assertStatusNotice;
import static com.yhs.livestreaming.chat.ChatSendFixtures.body;
import static com.yhs.livestreaming.chat.ChatSendFixtures.send;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verifyNoInteractions;

import com.yhs.livestreaming.broadcast.app.BroadcastService;
import com.yhs.livestreaming.broadcast.app.api.BroadcastDeletedEvent;
import com.yhs.livestreaming.broadcast.app.api.BroadcastResumedEvent;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStartedEvent;
import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.broadcast.app.api.BroadcastTransitionApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastTransitionResult;
import com.yhs.livestreaming.chat.app.ChatBroadcastNoticePublisher;
import com.yhs.livestreaming.global.security.jwt.AccessTokenIssuer;
import com.yhs.livestreaming.member.app.session.LoginSessionStore;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import testsupport.AppIntegrationTest;
import testsupport.RawStompClient;

/**
 * CH-T021(CH-D028~CH-D032): 실제 방송 전이·삭제 명령의 커밋이 그 방송 구독자에게 알림으로 전파되는지를 실제 포트 서버·PostgreSQL로 확인한다.
 * 알림 발행 포트를 감싼 대역은 발행을 붙잡거나 실패시키는 데만 쓰고, 그 밖에는 실제 STOMP 발행이다. "이벤트마다 한 번"은 정상 전파
 * 상황의 기준이며 운영 전달 보장이 아니다. 삭제된 방송의 기록 조회 404와 구독 거부는 CH-T005·CH-T009 테스트가 확인한다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AppIntegrationTest
@RecordApplicationEvents
@ExtendWith(OutputCaptureExtension.class)
class ChatBroadcastEventIntegrationTest {

    private static final long WAIT_SECONDS = 10;

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private AccessTokenIssuer issuer;

    @Autowired
    private LoginSessionStore sessions;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private BroadcastTransitionApi transitions;

    @Autowired
    private BroadcastService broadcastService;

    @Autowired
    private ApplicationEvents events;

    @MockitoSpyBean
    private ChatBroadcastNoticePublisher notices;

    private ChatSendFixtures f;

    @BeforeEach
    void setUp() {
        f = new ChatSendFixtures(port, jdbc, issuer, sessions, context);
    }

    @AfterEach
    void cleanUp() {
        reset(notices);
        f.cleanUp();
        redis.delete(redis.keys("auth:*"));
    }

    private void interrupt(long broadcast) {
        assertThat(transitions.interrupt(broadcast, f.activeSession(broadcast)))
                .isEqualTo(BroadcastTransitionResult.CHANGED);
    }

    private void publishStream(long broadcast) {
        assertThat(transitions.confirmPublish(broadcast, f.ownerOf(broadcast), UUID.randomUUID()))
                .isEqualTo(BroadcastTransitionResult.CHANGED);
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(WAIT_SECONDS, TimeUnit.SECONDS)) {
                throw new IllegalStateException("대기 제한 시간 초과");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    // ---- 정상 전파 ----

    @Test
    void everyTransitionReachesOnlyThatBroadcastsSubscribersOnce() throws Exception {
        long broadcast = f.broadcast("READY", false);
        long other = f.liveBroadcast();
        RawStompClient viewer = f.anonymousReady(broadcast);
        RawStompClient elsewhere = f.anonymousReady(other);

        publishStream(broadcast);
        assertStatusNotice(viewer.next(), broadcast, "LIVE", f.broadcastTime("started_at", broadcast));

        interrupt(broadcast);
        assertStatusNotice(viewer.next(), broadcast, "INTERRUPTED", f.broadcastTime("interrupted_at", broadcast));

        publishStream(broadcast); // 재연결 시각은 저장하지 않으므로 발행된 이벤트의 값과 비교한다
        assertStatusNotice(viewer.next(), broadcast, "LIVE",
                events.stream(BroadcastResumedEvent.class).findFirst().orElseThrow().occurredAt());

        assertThat(transitions.end(broadcast, f.ownerOf(broadcast))).isEqualTo(BroadcastTransitionResult.CHANGED);
        assertStatusNotice(viewer.next(), broadcast, "ENDED", f.broadcastTime("ended_at", broadcast));

        assertNothing(viewer);
        assertNothing(elsewhere);
    }

    @Test
    void deletionIsNotifiedAndKeepsConnectionAndMessages() throws Exception {
        long sender = f.member("event01");
        long broadcast = f.liveBroadcast();
        RawStompClient me = f.memberReady(f.accessToken(sender), broadcast);
        RawStompClient elsewhere = f.anonymousReady(f.liveBroadcast());
        send(me, broadcast, body(UUID.randomUUID(), "남는 메시지"));
        assertChatMessage(me, broadcast, "남는 메시지");
        transitions.end(broadcast, f.ownerOf(broadcast));
        assertStatusNotice(me.next(), broadcast, "ENDED", f.broadcastTime("ended_at", broadcast));
        List<Map<String, Object>> before = jdbc.queryForList("SELECT * FROM chat_messages");

        broadcastService.delete(broadcast, f.ownerOf(broadcast));

        assertDeletedNotice(me.next(), broadcast, f.broadcastTime("deleted_at", broadcast));
        assertThat(jdbc.queryForList("SELECT * FROM chat_messages")).hasSize(1).isEqualTo(before);
        UUID key = UUID.randomUUID();
        send(me, broadcast, body(key, "삭제 뒤"));
        assertPersonalError(me, "BROADCAST_NOT_FOUND", key); // 연결은 유지된다
        assertNothing(me);
        assertNothing(elsewhere);
    }

    // ---- 알림이 없어야 하는 경우 ----

    @Test
    void nothingIsPublishedBeforeCommitAndNoticeFollowsCommit() throws Exception {
        long broadcast = f.broadcast("ENDED", false);
        RawStompClient viewer = f.anonymousReady(broadcast);

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            broadcastService.delete(broadcast, f.ownerOf(broadcast));
            assertThat(events.stream(BroadcastDeletedEvent.class)).hasSize(1); // 이벤트는 이미 발행됐다
            verifyNoInteractions(notices);
            assertNothing(viewer);
        });

        assertDeletedNotice(viewer.next(), broadcast, f.broadcastTime("deleted_at", broadcast));
    }

    @Test
    void rolledBackChangeIsNotPublished() throws Exception {
        long broadcast = f.broadcast("ENDED", false);
        RawStompClient viewer = f.anonymousReady(broadcast);

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            broadcastService.delete(broadcast, f.ownerOf(broadcast));
            status.setRollbackOnly();
        });

        assertThat(events.stream(BroadcastDeletedEvent.class)).hasSize(1);
        assertNothing(viewer);
        verifyNoInteractions(notices);
    }

    @Test
    void eventWithoutTransactionIsNotPublished() throws Exception { // fallbackExecution을 켜지 않는다
        long broadcast = f.liveBroadcast();
        RawStompClient viewer = f.anonymousReady(broadcast);

        context.publishEvent(new BroadcastStartedEvent(UUID.randomUUID(), broadcast, f.ownerOf(broadcast),
                UUID.randomUUID(), Instant.now()));

        assertNothing(viewer);
        verifyNoInteractions(notices);
    }

    @Test
    void requestsThatChangeNothingAreNotPublished() throws Exception {
        long live = f.liveBroadcast();
        long ended = f.broadcast("ENDED", false);
        RawStompClient liveViewer = f.anonymousReady(live);
        RawStompClient endedViewer = f.anonymousReady(ended);

        assertThat(transitions.interrupt(live, UUID.randomUUID())).isEqualTo(BroadcastTransitionResult.STALE_IGNORED);
        assertThat(transitions.end(ended, f.ownerOf(ended))).isEqualTo(BroadcastTransitionResult.ALREADY_APPLIED);

        assertNothing(liveViewer);
        assertNothing(endedViewer);
        verifyNoInteractions(notices);
    }

    // ---- 지연·순서 역전·실패 ----

    /** 중단 알림의 발행을 붙잡은 채 복구를 먼저 알린다. 알림 값은 이벤트 그대로이고 전송 판정은 늘 커밋된 상태를 따른다(CH-D029). */
    @Test
    void reversedNoticesKeepEventValuesAndDoNotAffectStateOrSend() throws Exception {
        long sender = f.member("event02");
        long broadcast = f.liveBroadcast();
        RawStompClient me = f.memberReady(f.accessToken(sender), broadcast);
        CountDownLatch reached = new CountDownLatch(1);
        CountDownLatch proceed = new CountDownLatch(1);
        doAnswer(call -> {
            reached.countDown();
            await(proceed);
            return call.callRealMethod();
        }).when(notices).publishStatusChanged(eq(broadcast), eq(BroadcastState.INTERRUPTED), any());
        CompletableFuture<Void> interrupting = CompletableFuture.runAsync(() -> interrupt(broadcast));
        Instant interruptedAt;
        try {
            await(reached); // 중단은 커밋됐고 알림만 아직 나가지 않았다
            interruptedAt = f.broadcastTime("interrupted_at", broadcast);
            UUID blocked = UUID.randomUUID();
            send(me, broadcast, body(blocked, "알림보다 먼저"));
            assertPersonalError(me, "CHAT_BROADCAST_NOT_LIVE", blocked);

            publishStream(broadcast);
            Instant resumedAt = events.stream(BroadcastResumedEvent.class).findFirst().orElseThrow().occurredAt();
            assertStatusNotice(me.next(), broadcast, "LIVE", resumedAt);
            assertThat(interruptedAt).isBefore(resumedAt);
        } finally {
            proceed.countDown();
            interrupting.get(WAIT_SECONDS, TimeUnit.SECONDS);
        }

        assertStatusNotice(me.next(), broadcast, "INTERRUPTED", interruptedAt); // 늦게 온 오래된 알림
        assertThat(f.broadcastStatus(broadcast)).isEqualTo("LIVE");
        send(me, broadcast, body(UUID.randomUUID(), "역전 뒤"));
        assertChatMessage(me, broadcast, "역전 뒤");
    }

    @Test
    void publishFailureDoesNotReachTheCallerAndSendStillFollowsCommittedState(CapturedOutput output) throws Exception {
        long sender = f.member("event03");
        long broadcast = f.liveBroadcast();
        RawStompClient me = f.memberReady(f.accessToken(sender), broadcast);
        doThrow(new IllegalStateException("secret broker detail")).when(notices)
                .publishStatusChanged(anyLong(), any(), any());
        doThrow(new IllegalStateException("secret broker detail")).when(notices).publishDeleted(anyLong(), any());

        interrupt(broadcast); // 호출자는 CHANGED를 받는다

        assertThat(f.broadcastStatus(broadcast)).isEqualTo("INTERRUPTED");
        UUID blocked = UUID.randomUUID();
        send(me, broadcast, body(blocked, "알림 없이"));
        assertPersonalError(me, "CHAT_BROADCAST_NOT_LIVE", blocked);
        assertThat(transitions.end(broadcast, f.ownerOf(broadcast))).isEqualTo(BroadcastTransitionResult.CHANGED);
        broadcastService.delete(broadcast, f.ownerOf(broadcast));
        assertThat(f.broadcastTime("deleted_at", broadcast)).isNotNull();
        assertNothing(me);
        assertThat(output).contains("broadcastId=" + broadcast).contains("event=BroadcastInterruptedEvent")
                .contains("event=BroadcastEndedEvent").contains("event=BroadcastDeletedEvent")
                .doesNotContain("secret broker detail");
    }
}
