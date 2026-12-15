package com.yhs.livestreaming.chat;

import static com.yhs.livestreaming.chat.ChatSendFixtures.CHAT_MESSAGE;
import static com.yhs.livestreaming.chat.ChatSendFixtures.PERSONAL_ERROR;
import static com.yhs.livestreaming.chat.ChatSendFixtures.STATUS_CHANGED;
import static com.yhs.livestreaming.chat.ChatSendFixtures.assertChatMessage;
import static com.yhs.livestreaming.chat.ChatSendFixtures.assertNothing;
import static com.yhs.livestreaming.chat.ChatSendFixtures.assertPersonalError;
import static com.yhs.livestreaming.chat.ChatSendFixtures.assertStatusNotice;
import static com.yhs.livestreaming.chat.ChatSendFixtures.body;
import static com.yhs.livestreaming.chat.ChatSendFixtures.receiveByType;
import static com.yhs.livestreaming.chat.ChatSendFixtures.send;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;

import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import com.yhs.livestreaming.broadcast.app.api.BroadcastTransitionApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastTransitionResult;
import com.yhs.livestreaming.global.security.jwt.AccessTokenIssuer;
import com.yhs.livestreaming.member.app.session.LoginSessionStore;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import testsupport.AppIntegrationTest;
import testsupport.RawStompClient;
import testsupport.RawStompClient.Frame;

/**
 * CH-T022(CH-W05·CH-W07 몫, CH-D020, 상태 알림 소비자가 있는 상태): 방송 상태 전환과 메시지 저장 경쟁. 허용 기준은 "상태 판정 시점에 커밋된 상태가 LIVE"다. 상태 조회 공개
 * 계약을 감싼 대역이 판정 직전·직후에 멈춰 서고, 그사이 실제 상태 전환 명령(BroadcastTransitionApi.interrupt, 자기 트랜잭션 커밋)을 끼워 넣어
 * 두 순서를 결정적으로 만든다. 시간 지연(sleep)에 기대지 않는다. 판정은 채팅 저장 잠금을 얻은 뒤에 하므로 대역이 멈춘 동안 그 잠금을 쥐고
 * 있고, 상태 전환은 채팅 잠금을 기다리지 않는다(broadcast 계약 불변, CH-D020 (3)).
 *
 * <p>CH-T016(CH-W05 몫): 같은 키·같은 방송의 동시 재전송. 테스트가 방송 저장 잠금을 쥔 채 두 연결이 같은 요청을 보내고, 두 요청이 모두 그
 * 잠금을 기다리는 것을 {@code pg_locks}로 확인한 뒤 잠금을 푼다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "chat.message.lock-timeout=30s") // 대기 확인보다 충분히 긴 한도
@AppIntegrationTest
class ChatSendStateRaceIntegrationTest {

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
    private BroadcastTransitionApi transitions;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @MockitoSpyBean
    private BroadcastQueryApi broadcasts;

    private ChatSendFixtures f;
    private final CountDownLatch reached = new CountDownLatch(1);
    private final CountDownLatch proceed = new CountDownLatch(1);

    @BeforeEach
    void setUp() {
        f = new ChatSendFixtures(port, jdbc, issuer, sessions, context);
    }

    @AfterEach
    void cleanUp() {
        proceed.countDown();
        reset(broadcasts);
        f.cleanUp();
        redis.delete(redis.keys("auth:*"));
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

    private long chatLockWaiters() {
        return jdbc.queryForObject("SELECT count(*) FROM pg_locks WHERE locktype = 'advisory' AND NOT granted "
                + "AND classid = 1128808788", Long.class);
    }

    private String chatLockHolders() {
        return jdbc.queryForObject("SELECT count(*) FROM pg_locks WHERE locktype = 'advisory' AND granted "
                + "AND classid = 1128808788", String.class); // 0x43484154 "CHAT"
    }

    @Test
    void transitionCommittedBeforeJudgementRejectsMessage() throws Exception {
        long sender = f.member("race01");
        long broadcast = f.liveBroadcast();
        RawStompClient me = f.memberReady(f.accessToken(sender), broadcast);
        doAnswer(call -> { // 판정 직전에 멈춘다(잠금은 이미 얻었다)
            reached.countDown();
            await(proceed);
            return call.callRealMethod();
        }).when(broadcasts).findStatus(anyLong());
        UUID key = UUID.randomUUID();

        send(me, broadcast, body(key, "판정 전 전환"));
        await(reached);
        assertThat(chatLockHolders()).isEqualTo("1");
        assertThat(transitions.interrupt(broadcast, f.activeSession(broadcast)))
                .isEqualTo(BroadcastTransitionResult.CHANGED);
        proceed.countDown();

        Map<String, Frame> received = receiveByType(me, 2);
        assertPersonalError(received.get(PERSONAL_ERROR), "CHAT_BROADCAST_NOT_LIVE", key);
        assertStatusNotice(received.get(STATUS_CHANGED), broadcast, "INTERRUPTED",
                f.broadcastTime("interrupted_at", broadcast));
        assertThat(f.messageCount(broadcast)).isZero();
    }

    @Test
    void transitionCommittedAfterJudgementDoesNotBlockMessage() throws Exception {
        long sender = f.member("race02");
        long broadcast = f.liveBroadcast();
        RawStompClient me = f.memberReady(f.accessToken(sender), broadcast);
        doAnswer(call -> { // 판정(LIVE를 읽음) 직후, 저장 전에 멈춘다
            @SuppressWarnings("unchecked")
            Optional<BroadcastStatusView> judged = (Optional<BroadcastStatusView>) call.callRealMethod();
            reached.countDown();
            await(proceed);
            return judged;
        }).when(broadcasts).findStatus(anyLong());

        send(me, broadcast, body(UUID.randomUUID(), "판정 뒤 전환"));
        await(reached);
        assertThat(transitions.interrupt(broadcast, f.activeSession(broadcast)))
                .isEqualTo(BroadcastTransitionResult.CHANGED); // 채팅 잠금을 기다리지 않고 커밋된다
        proceed.countDown();

        Map<String, Frame> received = receiveByType(me, 2);
        assertChatMessage(received.get(CHAT_MESSAGE), broadcast, "판정 뒤 전환");
        assertStatusNotice(received.get(STATUS_CHANGED), broadcast, "INTERRUPTED",
                f.broadcastTime("interrupted_at", broadcast));
        assertThat(f.messageCount(broadcast)).isEqualTo(1);
        reset(broadcasts);
        assertThat(broadcasts.findStatus(broadcast)).get().extracting(BroadcastStatusView::status)
                .isEqualTo(BroadcastState.INTERRUPTED);
    }

    @Test
    void concurrentSameRetryIsSavedAndPropagatedOnce() throws Exception {
        long sender = f.member("race03");
        long broadcast = f.liveBroadcast();
        assertThat(broadcast).isLessThan(Integer.MAX_VALUE); // objid = 방송 ID
        String token = f.accessToken(sender);
        RawStompClient first = f.memberReady(token, broadcast);
        RawStompClient second = f.memberReady(token, broadcast);
        RawStompClient viewer = f.anonymousReady(broadcast);
        CountDownLatch held = new CountDownLatch(1);
        CompletableFuture<Void> holder = CompletableFuture.runAsync(() ->
                new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                    jdbc.queryForList("SELECT pg_advisory_xact_lock(1128808788, ?)", (int) broadcast);
                    held.countDown();
                    await(proceed);
                }));
        await(held);
        String request = body(UUID.randomUUID(), "동시 재전송");

        send(first, broadcast, request);
        send(second, broadcast, request);
        long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (chatLockWaiters() < 2 && System.nanoTime() < limit) {
            Thread.sleep(10); // 상태 확인 간격일 뿐 순서는 대기 확인으로 정한다
        }
        assertThat(chatLockWaiters()).isEqualTo(2);
        proceed.countDown();
        holder.get(WAIT_SECONDS, TimeUnit.SECONDS);

        assertChatMessage(viewer, broadcast, "동시 재전송");
        assertChatMessage(first, broadcast, "동시 재전송");
        assertChatMessage(second, broadcast, "동시 재전송");
        assertNothing(viewer);
        assertNothing(first);
        assertNothing(second);
        assertThat(f.messageCount(broadcast)).isEqualTo(1);
    }
}
