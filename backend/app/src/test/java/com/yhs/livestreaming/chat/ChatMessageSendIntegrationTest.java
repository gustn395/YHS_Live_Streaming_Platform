package com.yhs.livestreaming.chat;

import static com.yhs.livestreaming.chat.ChatSendFixtures.CHAT_MESSAGE;
import static com.yhs.livestreaming.chat.ChatSendFixtures.PERSONAL_ERROR;
import static com.yhs.livestreaming.chat.ChatSendFixtures.STATUS_CHANGED;
import static com.yhs.livestreaming.chat.ChatSendFixtures.assertChatMessage;
import static com.yhs.livestreaming.chat.ChatSendFixtures.assertErrorAndClosed;
import static com.yhs.livestreaming.chat.ChatSendFixtures.assertNothing;
import static com.yhs.livestreaming.chat.ChatSendFixtures.assertPersonalError;
import static com.yhs.livestreaming.chat.ChatSendFixtures.assertStatusNotice;
import static com.yhs.livestreaming.chat.ChatSendFixtures.body;
import static com.yhs.livestreaming.chat.ChatSendFixtures.receiveByType;
import static com.yhs.livestreaming.chat.ChatSendFixtures.send;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

import com.jayway.jsonpath.JsonPath;
import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastTransitionApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastTransitionResult;
import com.yhs.livestreaming.global.security.jwt.AccessTokenIssuer;
import com.yhs.livestreaming.member.app.api.MemberQueryApi;
import com.yhs.livestreaming.member.app.session.LoginSessionStore;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
 * 메시지 전송·저장·전파를 실제 포트 서버·실제 Access 쿠키·Redis 로그인 세션·PostgreSQL로 확인한다(CH-D020~CH-D024, CH-T012 CH-W05 몫).
 * 저장·전파(CH-T013·T004), 발신자 위조 차단·비로그인 SEND(CH-T008·T007), 커밋 뒤 전파 실패(CH-T014), 입력·형식 오류(CH-T015·T008), 멱등(CH-T016), 상태별 차단·복구(CH-T017·T018),
 * 개인 오류의 연결 단위 전달과 내부 오류(CH-T019), 잠금 대기 한도(CH-T049), XSS 안전(CH-T032), selector 미지원, 개인 큐 구독(CH-T009).
 * 상태 전환 경쟁(CH-T022)은 {@link ChatSendStateRaceIntegrationTest}다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "chat.message.lock-timeout=500ms")
@AppIntegrationTest
class ChatMessageSendIntegrationTest {

    /** chat 저장 잠금 키 classid(ASCII "CHAT", module.md 2장). 작은 방송 ID의 objid는 방송 ID 그대로다. */
    private static final int CHAT_LOCK_CLASS_ID = 0x43484154;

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

    @MockitoSpyBean
    private MemberQueryApi members;

    @MockitoSpyBean
    private BroadcastQueryApi broadcasts;

    private ChatSendFixtures f;

    @BeforeEach
    void setUp() {
        f = new ChatSendFixtures(port, jdbc, issuer, sessions, context);
    }

    @AfterEach
    void cleanUp() {
        reset(members, broadcasts);
        f.cleanUp();
        redis.delete(redis.keys("auth:*"));
    }

    // ---- 저장·전파 (CH-T013, CH-T004, CH-T012, CH-T008) ----

    @Test
    void liveMessageIsSavedAndPropagatedToEverySubscriberOfThatBroadcastOnly() throws Exception {
        long sender = f.member("sender01");
        long broadcast = f.liveBroadcast();
        long other = f.liveBroadcast();
        RawStompClient me = f.memberReady(f.accessToken(sender), broadcast);
        RawStompClient viewer = f.anonymousReady(broadcast);
        RawStompClient elsewhere = f.anonymousReady(other);
        UUID key = UUID.randomUUID();

        send(me, broadcast, "{\"clientMessageId\":\"" + key + "\",\"content\":\" 안녕하세요! \",\"senderId\":999,"
                + "\"unknown\":true}");

        Frame mine = assertChatMessage(me, broadcast, "안녕하세요!");
        Frame theirs = assertChatMessage(viewer, broadcast, "안녕하세요!");
        assertThat(theirs.body()).isEqualTo(mine.body());
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT id, sender_id, client_message_id, content, created_at FROM chat_messages WHERE broadcast_id = ?",
                broadcast);
        assertThat(row).containsEntry("sender_id", sender).containsEntry("client_message_id", key)
                .containsEntry("content", "안녕하세요!");
        assertThat(((Number) JsonPath.read(mine.body(), "$.data.messageId")).longValue()).isEqualTo(row.get("id"));
        assertThat(((Number) JsonPath.read(mine.body(), "$.data.broadcastId")).longValue()).isEqualTo(broadcast);
        assertThat(((Number) JsonPath.read(mine.body(), "$.data.senderId")).longValue()).isEqualTo(sender);
        assertThat((String) JsonPath.read(mine.body(), "$.data.senderNickname")).isEqualTo("sender01");
        assertThat((String) JsonPath.read(mine.body(), "$.data.messageType")).isEqualTo("TEXT");
        Instant createdAt = ((java.sql.Timestamp) row.get("created_at")).toInstant();
        assertThat(Instant.parse(JsonPath.read(mine.body(), "$.data.createdAt"))).isEqualTo(createdAt);
        assertNothing(elsewhere);
        assertNothing(me); // 별도 성공 응답·개인 오류 없음
    }

    @Test
    void scriptLikeContentIsStoredAndPropagatedVerbatim() throws Exception { // CH-T032
        long sender = f.member("sender02");
        long broadcast = f.liveBroadcast();
        RawStompClient me = f.memberReady(f.accessToken(sender), broadcast);
        String script = "<script>alert('x')</script>&lt;";

        send(me, broadcast, body(UUID.randomUUID(), script));

        assertChatMessage(me, broadcast, script);
        assertThat(jdbc.queryForObject("SELECT content FROM chat_messages", String.class)).isEqualTo(script);
    }

    @Test
    void selectorHeaderDoesNotFilterTopicDelivery() throws Exception { // selector 헤더 지원 꺼짐
        long sender = f.member("sender03");
        long broadcast = f.liveBroadcast();
        RawStompClient me = f.memberReady(f.accessToken(sender), broadcast);
        RawStompClient filtered = f.anonymousConnected();
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("id", "sel");
        headers.put("destination", "/topic/chat/" + broadcast);
        headers.put("selector", "headers.never == 'match'");
        filtered.send("SUBSCRIBE", headers, null);
        f.awaitExtraTopicSubscription(broadcast);

        send(me, broadcast, body(UUID.randomUUID(), "필터 없음"));

        assertChatMessage(filtered, broadcast, "필터 없음");
    }

    @Test
    void anonymousValidSendIsNeitherSavedNorPropagated() throws Exception { // CH-T007 CH-W05 몫
        long broadcast = f.liveBroadcast();
        RawStompClient viewer = f.anonymousReady(broadcast);
        RawStompClient anonymous = f.anonymousConnected();

        send(anonymous, broadcast, body(UUID.randomUUID(), "비로그인"));

        assertErrorAndClosed(anonymous, "AUTH_UNAUTHENTICATED");
        assertNothing(viewer);
        assertThat(f.totalMessages()).isZero();
    }

    // ---- 커밋 뒤 전파 실패 (CH-T014) ----

    @Test
    void propagationFailureAfterCommitKeepsMessageAndIsNotReportedAsFailure() throws Exception {
        long sender = f.member("sender04");
        long broadcast = f.liveBroadcast();
        RawStompClient me = f.memberReady(f.accessToken(sender), broadcast);
        RawStompClient viewer = f.anonymousReady(broadcast);
        doThrow(new IllegalStateException("member lookup failed")).when(members).findById(anyLong());

        send(me, broadcast, body(UUID.randomUUID(), "저장은 됨"));

        assertNothing(viewer);
        assertNothing(me);
        assertThat(me.isClosed()).isFalse();
        assertThat(f.messageCount(broadcast)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT content FROM chat_messages", String.class)).isEqualTo("저장은 됨");

        reset(members);
        send(me, broadcast, body(UUID.randomUUID(), "다음은 전파"));
        assertChatMessage(viewer, broadcast, "다음은 전파");
    }

    // ---- 입력·형식 오류 (CH-T015) ----

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "줄\n바꿈", "탭\t"})
    void invalidContentIsPersonalErrorAndConnectionStays(String content) throws Exception {
        long sender = f.member("sender05");
        long broadcast = f.liveBroadcast();
        RawStompClient me = f.memberReady(f.accessToken(sender), broadcast);
        UUID key = UUID.randomUUID();

        send(me, broadcast, body(key, content));

        assertPersonalError(me, "COMMON_INVALID_INPUT", key);
        assertThat(f.totalMessages()).isZero();
        send(me, broadcast, body(UUID.randomUUID(), "정상"));
        assertChatMessage(me, broadcast, "정상");
    }

    @Test
    void over300CodePointsIsRejectedAnd300IsAccepted() throws Exception {
        long sender = f.member("sender06");
        long broadcast = f.liveBroadcast();
        RawStompClient me = f.memberReady(f.accessToken(sender), broadcast);
        UUID tooLong = UUID.randomUUID();

        send(me, broadcast, body(tooLong, "😀".repeat(301)));
        assertPersonalError(me, "COMMON_INVALID_INPUT", tooLong);

        send(me, broadcast, body(UUID.randomUUID(), "😀".repeat(300)));
        assertChatMessage(me, broadcast, "😀".repeat(300));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{not json", "[]", "{\"clientMessageId\":\"not-a-uuid\",\"content\":\"hi\"}",
            "{\"content\":\"hi\"}", "{\"clientMessageId\":123,\"content\":\"hi\"}"})
    void unreadableOrMissingClientMessageIdIsInvalidInputWithNullId(String raw) throws Exception {
        long sender = f.member("sender07");
        long broadcast = f.liveBroadcast();
        RawStompClient me = f.memberReady(f.accessToken(sender), broadcast);

        send(me, broadcast, raw);

        assertPersonalError(me, "COMMON_INVALID_INPUT", null);
        assertThat(f.totalMessages()).isZero();
    }

    @Test
    void missingContentIsInvalidInputWithClientMessageId() throws Exception {
        long sender = f.member("sender08");
        long broadcast = f.liveBroadcast();
        RawStompClient me = f.memberReady(f.accessToken(sender), broadcast);
        UUID key = UUID.randomUUID();

        send(me, broadcast, "{\"clientMessageId\":\"" + key + "\"}");

        assertPersonalError(me, "COMMON_INVALID_INPUT", key);
    }

    // ---- 멱등 (CH-T016) ----

    @Test
    void sameRetryIsSavedAndPropagatedOnlyOnce() throws Exception {
        long sender = f.member("sender09");
        long broadcast = f.liveBroadcast();
        RawStompClient me = f.memberReady(f.accessToken(sender), broadcast);
        RawStompClient viewer = f.anonymousReady(broadcast);
        UUID key = UUID.randomUUID();

        send(me, broadcast, body(key, "한 번만"));
        assertChatMessage(viewer, broadcast, "한 번만");
        send(me, broadcast, body(key, " 한 번만 "));

        assertNothing(viewer);
        assertChatMessage(me, broadcast, "한 번만");
        assertNothing(me);
        assertThat(f.messageCount(broadcast)).isEqualTo(1);
    }

    @Test
    void sameKeyWithDifferentContentOrBroadcastIsConflict() throws Exception {
        long sender = f.member("sender10");
        long broadcast = f.liveBroadcast();
        long other = f.liveBroadcast();
        RawStompClient me = f.memberReady(f.accessToken(sender), broadcast);
        UUID key = UUID.randomUUID();
        send(me, broadcast, body(key, "원본"));
        assertChatMessage(me, broadcast, "원본");

        send(me, broadcast, body(key, "다른 본문"));
        assertPersonalError(me, "CHAT_MESSAGE_ID_CONFLICT", key);
        send(me, other, body(key, "원본"));
        assertPersonalError(me, "CHAT_MESSAGE_ID_CONFLICT", key);
        assertThat(f.totalMessages()).isEqualTo(1);
    }

    @Test
    void sameRetryAfterBroadcastEndedIsSilentSuccess() throws Exception {
        long sender = f.member("sender11");
        long broadcast = f.liveBroadcast();
        RawStompClient me = f.memberReady(f.accessToken(sender), broadcast);
        UUID key = UUID.randomUUID();
        send(me, broadcast, body(key, "끝나기 전"));
        assertChatMessage(me, broadcast, "끝나기 전");
        f.endDirectly(broadcast);

        send(me, broadcast, body(key, "끝나기 전"));

        assertNothing(me);
        assertThat(f.messageCount(broadcast)).isEqualTo(1);
    }

    @Test
    void sameRetryOfLogicallyDeletedMessageIsSilentAndNeverExposesContent() throws Exception {
        long sender = f.member("sender12");
        long broadcast = f.liveBroadcast();
        RawStompClient me = f.memberReady(f.accessToken(sender), broadcast);
        UUID key = UUID.randomUUID();
        send(me, broadcast, body(key, "지울 본문"));
        assertChatMessage(me, broadcast, "지울 본문");
        jdbc.update("UPDATE chat_messages SET deleted_at = now() WHERE client_message_id = ?", key);
        RawStompClient viewer = f.anonymousReady(broadcast);

        send(me, broadcast, body(key, "지울 본문"));

        assertNothing(me);
        assertNothing(viewer);
        assertThat(f.messageCount(broadcast)).isEqualTo(1);
    }

    @Test
    void retryStillPassesSessionRevalidation() throws Exception {
        long sender = f.member("sender13");
        long broadcast = f.liveBroadcast();
        String token = f.accessToken(sender);
        RawStompClient me = f.memberReady(token, broadcast);
        UUID key = UUID.randomUUID();
        send(me, broadcast, body(key, "재검증"));
        assertChatMessage(me, broadcast, "재검증");
        redis.delete(redis.keys("auth:*")); // 로그인 세션 폐기

        send(me, broadcast, body(key, "재검증"));

        assertErrorAndClosed(me, "AUTH_UNAUTHENTICATED");
    }

    // ---- 방송 상태 (CH-T017, CH-T018) ----

    @ParameterizedTest
    @ValueSource(strings = {"READY", "INTERRUPTED", "ENDED"})
    void notLiveBroadcastIsRejected(String status) throws Exception {
        long sender = f.member("sender14");
        long broadcast = f.broadcast(status, false);
        RawStompClient me = f.memberReady(f.accessToken(sender), broadcast);
        UUID key = UUID.randomUUID();

        send(me, broadcast, body(key, "막힘"));

        assertPersonalError(me, "CHAT_BROADCAST_NOT_LIVE", key);
        assertThat(f.totalMessages()).isZero();
    }

    @Test
    void missingAndDeletedBroadcastAreBothNotFound() throws Exception {
        long sender = f.member("sender15");
        long live = f.liveBroadcast();
        long deleted = f.broadcast("ENDED", true); // 삭제는 READY·ENDED만 가능하다
        RawStompClient me = f.memberReady(f.accessToken(sender), live);
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();

        send(me, deleted, body(first, "삭제된 방송"));
        assertPersonalError(me, "BROADCAST_NOT_FOUND", first);
        send(me, 987654321L, body(second, "없는 방송"));
        assertPersonalError(me, "BROADCAST_NOT_FOUND", second);
        assertThat(f.totalMessages()).isZero();
    }

    @Test
    void sendingWorksAgainAfterInterruptedBroadcastResumes() throws Exception { // CH-T018(CH-W07: 이벤트 소비 포함)
        long sender = f.member("sender16");
        long broadcast = f.liveBroadcast();
        RawStompClient me = f.memberReady(f.accessToken(sender), broadcast);
        assertThat(transitions.interrupt(broadcast, f.activeSession(broadcast)))
                .isEqualTo(BroadcastTransitionResult.CHANGED);
        Instant interruptedAt = f.broadcastTime("interrupted_at", broadcast);
        UUID blocked = UUID.randomUUID();
        send(me, broadcast, body(blocked, "중단 중"));
        Map<String, Frame> whileInterrupted = receiveByType(me, 2);
        assertStatusNotice(whileInterrupted.get(STATUS_CHANGED), broadcast, "INTERRUPTED", interruptedAt);
        assertPersonalError(whileInterrupted.get(PERSONAL_ERROR), "CHAT_BROADCAST_NOT_LIVE", blocked);

        assertThat(transitions.confirmPublish(broadcast, f.ownerOf(broadcast), UUID.randomUUID()))
                .isEqualTo(BroadcastTransitionResult.CHANGED);
        send(me, broadcast, body(UUID.randomUUID(), "복구 뒤"));

        Map<String, Frame> afterResume = receiveByType(me, 2);
        assertThat((String) JsonPath.read(afterResume.get(STATUS_CHANGED).body(), "$.data.status")).isEqualTo("LIVE");
        assertChatMessage(afterResume.get(CHAT_MESSAGE), broadcast, "복구 뒤");
    }

    // ---- 개인 오류 전달 대상·내부 오류 (CH-T019) ----

    @Test
    void personalErrorGoesOnlyToTheSendingConnection() throws Exception {
        long sender = f.member("sender17");
        long someoneElse = f.member("sender18");
        long broadcast = f.liveBroadcast();
        String token = f.accessToken(sender);
        RawStompClient a = f.memberReady(token, broadcast);
        RawStompClient sameSession = f.memberReady(token, broadcast);
        RawStompClient otherMember = f.memberReady(f.accessToken(someoneElse), broadcast);
        UUID key = UUID.randomUUID();
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("destination", "/app/chat/" + broadcast + "/send");
        headers.put("content-type", "application/json");
        headers.put("simpSessionId", "spoofed"); // 클라이언트 헤더는 대상 결정에 쓰이지 않는다
        headers.put("user-name", "spoofed");

        a.send("SEND", headers, body(key, " "));

        assertPersonalError(a, "COMMON_INVALID_INPUT", key);
        assertNothing(sameSession);
        assertNothing(otherMember);
    }

    @Test
    void unexpectedInternalErrorIsErrorFrameAndClose() throws Exception {
        long sender = f.member("sender19");
        long broadcast = f.liveBroadcast();
        RawStompClient me = f.memberReady(f.accessToken(sender), broadcast);
        doThrow(new IllegalStateException("broadcast query exploded")).when(broadcasts).findStatus(broadcast);

        send(me, broadcast, body(UUID.randomUUID(), "내부 오류"));

        assertErrorAndClosed(me, "COMMON_INTERNAL_ERROR");
        assertThat(f.totalMessages()).isZero();
    }

    // ---- 개인 큐 구독 (CH-T009) ----

    @Test
    void anonymousConnectionCannotSubscribePersonalErrorQueue() throws Exception {
        RawStompClient anonymous = f.anonymousConnected();

        anonymous.subscribe("e", ChatSendFixtures.ERRORS);

        assertErrorAndClosed(anonymous, "AUTH_ACCESS_DENIED");
    }

    // ---- 잠금 대기 한도 (CH-T049) ----

    @Test
    void lockWaitBeyondLimitIsBusyAndSameKeyRetryAfterReleaseSucceeds() throws Exception {
        long sender = f.member("sender20");
        long broadcast = f.liveBroadcast();
        assertThat(broadcast).isLessThan(Integer.MAX_VALUE);
        RawStompClient me = f.memberReady(f.accessToken(sender), broadcast);
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<Void> holder = CompletableFuture.runAsync(() ->
                new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                    jdbc.queryForList("SELECT pg_advisory_xact_lock(?, ?)", CHAT_LOCK_CLASS_ID, (int) broadcast);
                    held.countDown();
                    try {
                        release.await(20, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }));
        assertThat(held.await(10, TimeUnit.SECONDS)).isTrue();
        UUID key = UUID.randomUUID();

        send(me, broadcast, body(key, "기다림"));
        assertPersonalError(me, "CHAT_SEND_BUSY", key);
        assertThat(f.totalMessages()).isZero();

        release.countDown();
        holder.get(10, TimeUnit.SECONDS);
        send(me, broadcast, body(key, "기다림"));
        assertChatMessage(me, broadcast, "기다림");
        assertThat(f.messageCount(broadcast)).isEqualTo(1);
    }
}
