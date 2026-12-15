package com.yhs.livestreaming.chat;

import static com.yhs.livestreaming.chat.ChatSendFixtures.assertChatMessage;
import static com.yhs.livestreaming.chat.ChatSendFixtures.assertMessageDeleted;
import static com.yhs.livestreaming.chat.ChatSendFixtures.assertNothing;
import static com.yhs.livestreaming.chat.ChatSendFixtures.body;
import static com.yhs.livestreaming.chat.ChatSendFixtures.send;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;

import com.jayway.jsonpath.JsonPath;
import com.yhs.livestreaming.broadcast.app.BroadcastService;
import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.chat.app.ChatSendResult;
import com.yhs.livestreaming.chat.app.ChatSendService;
import com.yhs.livestreaming.global.auth.AuthCookieNames;
import com.yhs.livestreaming.global.security.jwt.AccessTokenIssuer;
import com.yhs.livestreaming.member.app.api.MemberQueryApi;
import com.yhs.livestreaming.member.app.session.LoginSessionStore;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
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

/**
 * 메시지 삭제 REST와 삭제 알림(CH-D034~CH-D038). 실제 포트로 HTTP·STOMP를 함께 쓴다. 권한·대상(CH-T023), 논리 삭제·알림·경쟁(CH-T024),
 * 삭제 뒤 비노출(CH-T003 CH-W08 몫), 방송별 알림 격리(CH-T004 CH-W08 몫), 응답 코드(CH-T035 CH-W08 몫).
 *
 * <p>경쟁 순서는 공개 계약을 감싼 대역의 latch나 DB 행 잠금 대기 확인으로 고정한다. 시간 지연(sleep)으로 순서를 정하지 않는다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AppIntegrationTest
class ChatMessageDeleteIntegrationTest {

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
    private BroadcastService broadcastService;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @MockitoSpyBean
    private BroadcastQueryApi broadcasts;

    @MockitoSpyBean
    private MemberQueryApi members;

    @MockitoSpyBean
    private ChatSendService sends;

    private final HttpClient http = HttpClient.newHttpClient();
    private final CountDownLatch reached = new CountDownLatch(1);
    private final CountDownLatch proceed = new CountDownLatch(1);
    private ChatSendFixtures f;
    private String csrf;

    @BeforeEach
    void setUp() throws Exception {
        f = new ChatSendFixtures(port, jdbc, issuer, sessions, context);
        csrf = RawStompClient.issueCsrf(port);
    }

    @AfterEach
    void cleanUp() {
        proceed.countDown();
        reset(broadcasts, members, sends);
        f.cleanUp();
        redis.delete(redis.keys("auth:*"));
    }

    // ---- 도구 ----

    private long message(long broadcastId, long senderId, Duration age) {
        return jdbc.queryForObject("INSERT INTO chat_messages (broadcast_id, sender_id, client_message_id, message_type, "
                + "content, created_at) VALUES (?, ?, ?, 'TEXT', '본문', ?) RETURNING id", Long.class, broadcastId,
                senderId, UUID.randomUUID(), java.sql.Timestamp.from(Instant.now().minus(age)));
    }

    private long message(long broadcastId, long senderId) {
        return message(broadcastId, senderId, Duration.ofSeconds(10));
    }

    /** {@code token}이 null이면 Access 쿠키를, {@code csrfHeader}가 null이면 CSRF 헤더를 보내지 않는다. */
    private HttpRequest deleteRequest(String token, String csrfHeader, long broadcastId, Object messageId) {
        String cookie = "XSRF-TOKEN=" + csrf + (token == null ? "" : "; " + AuthCookieNames.ACCESS_TOKEN + "=" + token);
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port
                + "/api/v1/broadcasts/" + broadcastId + "/chats/" + messageId)).header("Cookie", cookie)
                .timeout(Duration.ofSeconds(2 * WAIT_SECONDS)).DELETE();
        if (csrfHeader != null) {
            request.header("X-XSRF-TOKEN", csrfHeader);
        }
        return request.build();
    }

    private HttpResponse<String> delete(String token, long broadcastId, Object messageId) throws Exception {
        return http.send(deleteRequest(token, csrf, broadcastId, messageId), HttpResponse.BodyHandlers.ofString());
    }

    private CompletableFuture<HttpResponse<String>> deleteAsync(String token, long broadcastId, long messageId) {
        return http.sendAsync(deleteRequest(token, csrf, broadcastId, messageId),
                HttpResponse.BodyHandlers.ofString());
    }

    private static void assertNoContent(HttpResponse<String> response) {
        assertThat(response.statusCode()).isEqualTo(204);
        assertThat(response.body()).isEmpty();
    }

    private static void assertProblem(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).startsWith("application/problem+json"));
        assertThat((String) JsonPath.read(response.body(), "$.code")).isEqualTo(code);
    }

    private Instant deletedAt(long messageId) {
        java.sql.Timestamp value = jdbc.queryForObject("SELECT deleted_at FROM chat_messages WHERE id = ?",
                java.sql.Timestamp.class, messageId);
        return value == null ? null : value.toInstant();
    }

    private List<Number> historyIds(long broadcastId) throws Exception {
        HttpResponse<String> response = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port
                + "/api/v1/broadcasts/" + broadcastId + "/chats")).GET().build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        return JsonPath.read(response.body(), "$.items[*].messageId");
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

    /** 이 호출 뒤 처음 끝나는 전송 처리({@link ChatSendService#send}) 한 건의 결과나 예외로 완료된다. */
    private CompletableFuture<ChatSendResult> nextSendResult() {
        CompletableFuture<ChatSendResult> result = new CompletableFuture<>();
        doAnswer(call -> {
            try {
                ChatSendResult sent = (ChatSendResult) call.callRealMethod();
                result.complete(sent);
                return sent;
            } catch (Throwable failure) {
                result.completeExceptionally(failure);
                throw failure;
            }
        }).when(sends).send(any());
        return result;
    }

    /** 메시지 행의 잠금을 기다리는 UPDATE가 {@code expected}개가 될 때까지 기다린다. */
    private void awaitRowLockWaiters(int expected) throws InterruptedException {
        long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (System.nanoTime() < limit) {
            Integer waiters = jdbc.queryForObject("SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock' "
                    + "AND query ILIKE 'update chat_messages%'", Integer.class);
            if (waiters != null && waiters == expected) {
                return;
            }
            Thread.sleep(10); // 상태 확인 간격일 뿐 순서는 대기 확인으로 정한다
        }
        throw new IllegalStateException("행 잠금 대기 확인 제한 시간 초과");
    }

    // ---- 권한 (CH-T023) ----

    @ParameterizedTest
    @ValueSource(strings = {"LIVE", "INTERRUPTED", "ENDED"})
    void senderAndBroadcastOwnerDeleteInEveryVisibleState(String state) throws Exception {
        long broadcast = f.broadcast(state, false);
        long sender = f.member("del01");
        long mine = message(broadcast, sender);
        long managed = message(broadcast, sender);
        long kept = message(broadcast, sender);

        assertNoContent(delete(f.accessToken(sender), broadcast, mine));
        assertNoContent(delete(f.accessToken(f.ownerOf(broadcast)), broadcast, managed));

        assertThat(deletedAt(mine)).isNotNull();
        assertThat(deletedAt(managed)).isNotNull();
        assertThat(historyIds(broadcast)).extracting(Number::longValue).containsExactly(kept);
    }

    @Test
    void otherMemberAndAdminRoleAreDeniedEvenAfterDeletion() throws Exception {
        long broadcast = f.liveBroadcast();
        long sender = f.member("del02");
        long message = message(broadcast, sender);
        String other = f.accessToken(f.member("del03"));
        String admin = f.accessToken(f.member("del04"), "ADMIN");

        assertProblem(delete(other, broadcast, message), 403, "AUTH_ACCESS_DENIED");
        assertProblem(delete(admin, broadcast, message), 403, "AUTH_ACCESS_DENIED");
        assertThat(deletedAt(message)).isNull();

        assertNoContent(delete(f.accessToken(sender), broadcast, message));
        Instant first = deletedAt(message);
        assertProblem(delete(other, broadcast, message), 403, "AUTH_ACCESS_DENIED");
        assertThat(deletedAt(message)).isEqualTo(first);
    }

    @Test
    void missingAuthenticationOrCsrfChangesNothing() throws Exception {
        long broadcast = f.liveBroadcast();
        long sender = f.member("del05");
        long message = message(broadcast, sender);
        String token = f.accessToken(sender);

        assertProblem(delete(null, broadcast, message), 401, "AUTH_UNAUTHENTICATED");
        for (String header : new String[] {null, "wrong-token"}) {
            assertProblem(http.send(deleteRequest(token, header, broadcast, message),
                    HttpResponse.BodyHandlers.ofString()), 403, "AUTH_CSRF_INVALID");
        }

        assertThat(deletedAt(message)).isNull();
    }

    // ---- 대상 (CH-T023, CH-T035) ----

    @Test
    void messageOutsideBroadcastMissingOrExpiredIsNotFound() throws Exception {
        long broadcast = f.liveBroadcast();
        long other = f.liveBroadcast();
        long sender = f.member("del06");
        String token = f.accessToken(sender);
        long elsewhere = message(other, sender);
        long expired = message(broadcast, sender, Duration.ofDays(31));
        long deletedAndExpired = message(broadcast, sender, Duration.ofDays(31));
        jdbc.update("UPDATE chat_messages SET deleted_at = created_at WHERE id = ?", deletedAndExpired);

        for (long id : new long[] {elsewhere, expired, deletedAndExpired, 987654321L, 0L}) {
            assertProblem(delete(token, broadcast, id), 404, "CHAT_MESSAGE_NOT_FOUND");
        }
        // A 방송 소유자가 자기 방송 경로로 B 방송 메시지를 지울 수 없다
        assertProblem(delete(f.accessToken(f.ownerOf(broadcast)), broadcast, elsewhere), 404,
                "CHAT_MESSAGE_NOT_FOUND");
        assertThat(deletedAt(elsewhere)).isNull();
        assertThat(deletedAt(expired)).isNull();
    }

    @Test
    void missingAndDeletedBroadcastAreNotFound() throws Exception {
        long deleted = f.broadcast("ENDED", true);
        long sender = f.member("del07");
        long message = message(deleted, sender);
        String token = f.accessToken(sender);

        assertProblem(delete(token, deleted, message), 404, "BROADCAST_NOT_FOUND");
        assertProblem(delete(token, 987654321L, message), 404, "BROADCAST_NOT_FOUND");
        assertThat(deletedAt(message)).isNull();
    }

    @Test
    void outOfRangeMessageIdIsInvalidInput() throws Exception {
        long broadcast = f.liveBroadcast();

        assertProblem(delete(f.accessToken(f.member("del08")), broadcast, "99999999999999999999"), 400,
                "COMMON_INVALID_INPUT");
    }

    // ---- 알림과 비노출 (CH-T024, CH-T004, CH-T003) ----

    @Test
    void deletionIsNotifiedOnceToThatBroadcastOnlyAndRetryNeverRevives() throws Exception {
        long broadcast = f.liveBroadcast();
        long sender = f.member("del09");
        String token = f.accessToken(sender);
        RawStompClient me = f.memberReady(token, broadcast);
        RawStompClient elsewhere = f.anonymousReady(f.liveBroadcast());
        UUID key = UUID.randomUUID();
        send(me, broadcast, body(key, "지울 본문"));
        long message = JsonPath.<Number>read(assertChatMessage(me, broadcast, "지울 본문").body(), "$.data.messageId")
                .longValue();

        assertNoContent(delete(token, broadcast, message));
        assertMessageDeleted(me.next(), broadcast, message);
        Instant first = deletedAt(message);

        assertNoContent(delete(token, broadcast, message)); // 반복 삭제
        CompletableFuture<ChatSendResult> retried = nextSendResult();
        send(me, broadcast, body(key, "지울 본문")); // 같은 키 재전송. 성공하면 응답이 없어 처리 완료를 따로 기다린다
        assertThat(retried.get(WAIT_SECONDS, TimeUnit.SECONDS)).isEqualTo(ChatSendResult.DUPLICATE);

        assertNothing(me);
        assertNothing(elsewhere);
        assertThat(deletedAt(message)).isEqualTo(first);
        assertThat(historyIds(broadcast)).isEmpty();
        assertThat(f.messageCount(broadcast)).isEqualTo(1);
    }

    @Test
    void concurrentDeletesBothSucceedWithFirstTimeAndOneNotice() throws Exception {
        long broadcast = f.liveBroadcast();
        long sender = f.member("del10");
        long message = message(broadcast, sender);
        String senderToken = f.accessToken(sender);
        String ownerToken = f.accessToken(f.ownerOf(broadcast));
        RawStompClient viewer = f.anonymousReady(broadcast);
        CompletableFuture<Void> holder = CompletableFuture.runAsync(() ->
                new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                    jdbc.queryForList("SELECT id FROM chat_messages WHERE id = ? FOR UPDATE", message);
                    reached.countDown();
                    await(proceed);
                }));
        await(reached);

        // 두 요청 모두 삭제 전 상태를 읽고 조건부 UPDATE에서 기다린다. 먼저 기다린 요청이 행 잠금을 먼저 얻는다
        CompletableFuture<HttpResponse<String>> first = deleteAsync(senderToken, broadcast, message);
        awaitRowLockWaiters(1);
        Instant between = Instant.now();
        CompletableFuture<HttpResponse<String>> second = deleteAsync(ownerToken, broadcast, message);
        awaitRowLockWaiters(2);
        proceed.countDown();
        holder.get(WAIT_SECONDS, TimeUnit.SECONDS);

        assertNoContent(first.get(WAIT_SECONDS, TimeUnit.SECONDS));
        assertNoContent(second.get(WAIT_SECONDS, TimeUnit.SECONDS));
        assertThat(deletedAt(message)).isNotNull().isBefore(between); // 나중 요청의 시각으로 덮어쓰지 않는다
        assertMessageDeleted(viewer.next(), broadcast, message);
        assertNothing(viewer);
    }

    @Test
    void deletionOvertakingNewMessagePropagationStaysDeleted() throws Exception { // CH-D038 (1)
        long broadcast = f.liveBroadcast();
        long sender = f.member("del11");
        String token = f.accessToken(sender);
        RawStompClient me = f.memberReady(token, broadcast);
        doAnswer(call -> { // 저장 커밋 뒤, 전파 직전(닉네임 조회)에서 멈춘다
            reached.countDown();
            await(proceed);
            return call.callRealMethod();
        }).when(members).findById(sender);

        send(me, broadcast, body(UUID.randomUUID(), "늦은 전파"));
        await(reached);
        long message = jdbc.queryForObject("SELECT id FROM chat_messages WHERE broadcast_id = ?", Long.class, broadcast);
        assertNoContent(delete(token, broadcast, message));
        assertMessageDeleted(me.next(), broadcast, message);
        Instant deletedAt = deletedAt(message);
        proceed.countDown();

        assertChatMessage(me, broadcast, "늦은 전파"); // 네트워크 전송은 막지 않는다(CH-D038 (3))
        assertThat(deletedAt(message)).isNotNull().isEqualTo(deletedAt);
        assertThat(historyIds(broadcast)).isEmpty();
    }

    // ---- 방송 삭제와의 경쟁 (CH-T023, CH-D035 (5)) ----

    @Test
    void broadcastDeletedBeforeExistenceCheckIsNotFound() throws Exception {
        long broadcast = f.broadcast("ENDED", false);
        long sender = f.member("del12");
        long message = message(broadcast, sender);
        String token = f.accessToken(sender);
        doAnswer(call -> {
            reached.countDown();
            await(proceed);
            return call.callRealMethod();
        }).when(broadcasts).findStatus(anyLong());

        CompletableFuture<HttpResponse<String>> response = deleteAsync(token, broadcast, message);
        await(reached);
        broadcastService.delete(broadcast, f.ownerOf(broadcast));
        proceed.countDown();

        assertProblem(response.get(WAIT_SECONDS, TimeUnit.SECONDS), 404, "BROADCAST_NOT_FOUND");
        assertThat(deletedAt(message)).isNull();
    }

    @Test
    void broadcastDeletedAfterExistenceCheckStillDeletesMessage() throws Exception {
        long broadcast = f.broadcast("ENDED", false);
        long sender = f.member("del13");
        long message = message(broadcast, sender);
        String token = f.accessToken(sender);
        doAnswer(call -> {
            Object judged = call.callRealMethod();
            reached.countDown();
            await(proceed);
            return judged;
        }).when(broadcasts).findStatus(anyLong());

        CompletableFuture<HttpResponse<String>> response = deleteAsync(token, broadcast, message);
        await(reached);
        broadcastService.delete(broadcast, f.ownerOf(broadcast));
        proceed.countDown();

        assertNoContent(response.get(WAIT_SECONDS, TimeUnit.SECONDS));
        assertThat(deletedAt(message)).isNotNull();
    }
}
