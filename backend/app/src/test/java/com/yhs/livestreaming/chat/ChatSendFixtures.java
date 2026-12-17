package com.yhs.livestreaming.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

import com.jayway.jsonpath.JsonPath;
import com.yhs.livestreaming.chat.app.ChatSendResult;
import com.yhs.livestreaming.chat.app.ChatSendService;
import com.yhs.livestreaming.global.auth.AuthCookieNames;
import com.yhs.livestreaming.global.security.jwt.AccessTokenIssuer;
import com.yhs.livestreaming.member.app.session.LoginSessionStore;
import com.yhs.livestreaming.member.app.session.NewLoginSession;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.broker.SimpleBrokerMessageHandler;
import org.springframework.messaging.simp.user.SimpUserRegistry;
import org.springframework.messaging.support.MessageBuilder;
import testsupport.RawStompClient;
import testsupport.RawStompClient.Frame;

/**
 * 채팅 app 통합 테스트(메시지 전송 CH-BE-04부터)의 준비·연결·기록 조회·단언 도구. 회원·방송은 SQL로 넣고, 로그인 연결은 실제 Access 쿠키와 Redis 로그인 세션으로
 * 만든다. 테스트가 끝나면 {@link #cleanUp()}으로 연결·데이터를 지운다.
 */
final class ChatSendFixtures {

    static final String ORIGIN = "https://app.test";
    static final int PROTOCOL_ERROR = 1002;
    static final String ERRORS = "/user/queue/errors";
    private static final Duration HISTORY_LIMIT = Duration.ofSeconds(20);
    static final String CHAT_MESSAGE = "CHAT_MESSAGE";
    static final String STATUS_CHANGED = "BROADCAST_STATUS_CHANGED";
    static final String DELETED = "BROADCAST_DELETED";
    /** {@link #receiveByType}에서 개인 오류 큐로 온 프레임의 종류 이름(프로토콜의 type이 아니다). */
    static final String PERSONAL_ERROR = "(personal error)";
    /** {@link #ERRORS} 구독이 브로커에 등록될 때 바뀌는 세션별 큐 이름의 접두사(뒤에 서버 WebSocket 세션 ID가 붙는다). */
    private static final String SESSION_ERROR_QUEUE_PREFIX = "/queue/errors-user";

    private final int port;
    private final JdbcTemplate jdbc;
    private final AccessTokenIssuer issuer;
    private final LoginSessionStore sessions;
    private final ApplicationContext context;
    private final List<RawStompClient> clients = new ArrayList<>();
    private int seq;

    ChatSendFixtures(int port, JdbcTemplate jdbc, AccessTokenIssuer issuer, LoginSessionStore sessions,
                     ApplicationContext context) {
        this.port = port;
        this.jdbc = jdbc;
        this.issuer = issuer;
        this.sessions = sessions;
        this.context = context;
    }

    void cleanUp() {
        clients.forEach(RawStompClient::abort);
        jdbc.update("DELETE FROM chat_messages");
        jdbc.update("DELETE FROM broadcast_stream_sessions");
        jdbc.update("DELETE FROM broadcasts");
        jdbc.update("DELETE FROM members");
    }

    // ---- 데이터 ----

    long member(String username) {
        return jdbc.queryForObject("INSERT INTO members (username, password_hash, email, email_verified, nickname, role, "
                + "account_type, account_status, created_at, updated_at) VALUES (?, 'x', ?, true, ?, 'USER', 'LOCAL', "
                + "'ACTIVE', now(), now()) RETURNING id", Long.class, username, username + "@example.com", username);
    }

    long broadcast(String status, boolean deleted) {
        long owner = member("owner" + (++seq));
        return jdbc.queryForObject("""
                INSERT INTO broadcasts (owner_id, title, description, stream_path_id, status, active_stream_session_id,
                    started_at, interrupted_at, reconnect_deadline_at, ended_at, deleted_at, version, created_at,
                    updated_at)
                SELECT ?, '방송', '설명', ?, s, CASE WHEN s = 'READY' THEN NULL ELSE gen_random_uuid() END,
                       CASE WHEN s = 'READY' THEN NULL ELSE t END,
                       CASE WHEN s = 'INTERRUPTED' THEN t + interval '1 second' END,
                       CASE WHEN s = 'INTERRUPTED' THEN now() + interval '1 hour' END,
                       CASE WHEN s = 'ENDED' THEN t + interval '1 second' END,
                       CASE WHEN ? THEN now() END,
                       0, now(), now()
                FROM (SELECT ?::varchar AS s, now() - interval '1 hour' AS t) x
                RETURNING id
                """, Long.class, owner, String.format("%032d", seq), deleted, status);
    }

    long liveBroadcast() {
        return broadcast("LIVE", false);
    }

    long ownerOf(long broadcastId) {
        return jdbc.queryForObject("SELECT owner_id FROM broadcasts WHERE id = ?", Long.class, broadcastId);
    }

    UUID activeSession(long broadcastId) {
        return jdbc.queryForObject("SELECT active_stream_session_id FROM broadcasts WHERE id = ?", UUID.class,
                broadcastId);
    }

    /** LIVE 방송을 종료 상태로 바꾼다(상태 열 제약을 지키는 직접 갱신, 전환 명령의 부수 효과 없이). */
    void endDirectly(long broadcastId) {
        jdbc.update("UPDATE broadcasts SET status = 'ENDED', ended_at = now() WHERE id = ?", broadcastId);
    }

    /** 방송 행의 시각 열(마이크로초). */
    Instant broadcastTime(String column, long broadcastId) {
        return jdbc.queryForObject("SELECT " + column + " FROM broadcasts WHERE id = ?", java.sql.Timestamp.class,
                broadcastId).toInstant();
    }

    String broadcastStatus(long broadcastId) {
        return jdbc.queryForObject("SELECT status FROM broadcasts WHERE id = ?", String.class, broadcastId);
    }

    long messageCount(long broadcastId) {
        return jdbc.queryForObject("SELECT count(*) FROM chat_messages WHERE broadcast_id = ?", Long.class,
                broadcastId);
    }

    long totalMessages() {
        return jdbc.queryForObject("SELECT count(*) FROM chat_messages", Long.class);
    }

    /** 로그인 세션(하루 유효)과 Access Token을 만든다. 같은 토큰으로 연 연결은 같은 로그인 세션이다. */
    String accessToken(long memberId) {
        return accessToken(memberId, "USER");
    }

    String accessToken(long memberId, String role) {
        String sid = ("WsSend" + memberId + "Sid" + "x".repeat(48)).substring(0, 43);
        Instant expiresAt = Instant.now().plus(Duration.ofDays(1));
        // Refresh Token 해시는 세션마다 달라야 한다(같으면 뒤 세션 생성이 앞 세션과 충돌한다)
        sessions.create(new NewLoginSession(sid, memberId, "%064x".formatted(memberId), expiresAt));
        return issuer.issue(memberId, role, sid, expiresAt).value();
    }

    // ---- 연결 ----

    RawStompClient memberConnected(String accessToken) throws Exception {
        String csrf = RawStompClient.issueCsrf(port);
        RawStompClient client = RawStompClient.open(port, ORIGIN,
                "XSRF-TOKEN=" + csrf + "; " + AuthCookieNames.ACCESS_TOKEN + "=" + accessToken);
        clients.add(client);
        client.connect(csrf);
        assertThat(client.next().command()).isEqualTo("CONNECTED");
        return client;
    }

    RawStompClient anonymousConnected() throws Exception {
        String csrf = RawStompClient.issueCsrf(port);
        RawStompClient client = RawStompClient.open(port, ORIGIN, "XSRF-TOKEN=" + csrf);
        clients.add(client);
        client.connect(csrf);
        assertThat(client.next().command()).isEqualTo("CONNECTED");
        return client;
    }

    /**
     * 로그인 연결에서 Topic과 개인 오류 큐를 구독하고 두 구독이 브로커에 등록될 때까지 기다린다. 개인 오류 큐는 이 연결의 서버
     * WebSocket 세션 ID로 확인한다(앞 테스트에서 끊긴 연결의 큐가 아직 남아 있어도 대기가 일찍 끝나지 않게).
     */
    RawStompClient memberReady(String accessToken, long broadcastId) throws Exception {
        Set<String> before = userSessionIds();
        RawStompClient client = memberConnected(accessToken);
        String sessionId = newSessionId(before);
        client.subscribe("t", "/topic/chat/" + broadcastId);
        client.subscribe("e", ERRORS);
        expectedTopic.merge(broadcastId, 1, Integer::sum);
        errorQueueSessions.add(sessionId);
        awaitRegistered(broadcastId);
        return client;
    }

    /** 화면(chatConnection.ts)과 같은 순서로 구독하고, 화면의 완료 기준인 Topic의 RECEIPT와 두 구독의 등록을 모두 확인한다. */
    RawStompClient memberReadyInScreenOrder(String accessToken, long broadcastId) throws Exception {
        Set<String> before = userSessionIds();
        RawStompClient client = memberConnected(accessToken);
        errorQueueSessions.add(newSessionId(before));
        client.subscribe("e", ERRORS);
        client.subscribeWithReceipt("t", "/topic/chat/" + broadcastId, "ready");
        assertReceipt(client, "ready");
        awaitExtraTopicSubscription(broadcastId);
        return client;
    }

    RawStompClient anonymousReady(long broadcastId) throws Exception {
        RawStompClient client = anonymousConnected();
        client.subscribe("t", "/topic/chat/" + broadcastId);
        expectedTopic.merge(broadcastId, 1, Integer::sum);
        awaitRegistered(broadcastId);
        return client;
    }

    /** 이 도구 밖에서 직접 보낸 Topic SUBSCRIBE 하나를 기대 수에 더하고 등록될 때까지 기다린다. */
    void awaitExtraTopicSubscription(long broadcastId) throws InterruptedException {
        expectedTopic.merge(broadcastId, 1, Integer::sum);
        awaitRegistered(broadcastId);
    }

    /**
     * {@link #memberReady}로 만든 연결이 개인 오류 큐 구독을 해제한 뒤 브로커에서 빠질 때까지 기다린다(최대 5초). 다음 프레임이 해제보다 먼저
     * 처리되지 않게 할 때 쓴다.
     */
    void awaitErrorQueuesReleased() throws InterruptedException {
        Instant limit = Instant.now().plusSeconds(5);
        while (!missingErrorQueues().equals(errorQueueSessions) && Instant.now().isBefore(limit)) {
            Thread.sleep(20);
        }
        assertThat(missingErrorQueues()).isEqualTo(errorQueueSessions);
        errorQueueSessions.clear();
    }

    private final java.util.Map<Long, Integer> expectedTopic = new java.util.HashMap<>();
    /** 이 fixture가 {@link #memberReady}로 만든 연결의 서버 WebSocket 세션 ID. */
    private final Set<String> errorQueueSessions = new HashSet<>();

    /**
     * 지금까지 보낸 SUBSCRIBE가 브로커에 모두 등록될 때까지 기다린다(최대 5초). Topic은 브로커 구독 registry의 그 Topic 구독 수로,
     * 개인 오류 큐는 이 fixture가 만든 세션마다 그 세션의 변환된 큐({@code /queue/errors-user{세션}})가 브로커에 있는지로 확인한다.
     */
    private void awaitRegistered(long broadcastId) throws InterruptedException {
        Instant limit = Instant.now().plusSeconds(5);
        while (Instant.now().isBefore(limit)) {
            if (topicSubscriptions(broadcastId) >= expectedTopic.get(broadcastId)
                    && missingErrorQueues().isEmpty()) {
                return;
            }
            Thread.sleep(20);
        }
        throw new IllegalStateException("구독 등록 대기 제한 시간 초과: topic=" + topicSubscriptions(broadcastId) + "/"
                + expectedTopic.get(broadcastId) + ", 등록 안 된 오류 큐 세션=" + missingErrorQueues());
    }

    /** 브로커 조회로 보이는 그 방송 Topic의 구독 수. */
    int topicSubscriptions(long broadcastId) {
        return brokerSubscriptions("/topic/chat/" + broadcastId);
    }

    private int brokerSubscriptions(String destination) {
        return count(broker().getSubscriptionRegistry().findSubscriptions(probe(destination)));
    }

    private Set<String> missingErrorQueues() {
        Set<String> missing = new HashSet<>();
        for (String sessionId : errorQueueSessions) {
            if (brokerSubscriptions(SESSION_ERROR_QUEUE_PREFIX + sessionId) == 0) {
                missing.add(sessionId);
            }
        }
        return missing;
    }

    /** 사용자 registry에 있는 모든 세션 ID. */
    private Set<String> userSessionIds() {
        Set<String> ids = new HashSet<>();
        context.getBean(SimpUserRegistry.class).getUsers()
                .forEach(user -> user.getSessions().forEach(session -> ids.add(session.getId())));
        return ids;
    }

    /**
     * 연결 직전 목록({@code before})에 없던 세션 하나의 ID. Spring은 CONNECTED 프레임을 보내기 전에 SessionConnectedEvent로 사용자
     * registry에 세션을 등록하므로, CONNECTED를 받은 뒤에는 기다리지 않고 바로 찾을 수 있다.
     */
    private String newSessionId(Set<String> before) {
        Set<String> added = userSessionIds();
        added.removeAll(before);
        assertThat(added).as("새 로그인 연결의 세션").hasSize(1);
        return added.iterator().next();
    }

    private SimpleBrokerMessageHandler broker() {
        return context.getBean(SimpleBrokerMessageHandler.class);
    }

    private static int count(org.springframework.util.MultiValueMap<String, String> subscriptions) {
        return subscriptions.values().stream().mapToInt(List::size).sum();
    }

    private static Message<byte[]> probe(String destination) {
        SimpMessageHeaderAccessor accessor = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
        accessor.setDestination(destination);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    // ---- 전송·단언 ----

    static String body(UUID clientMessageId, String content) {
        return "{\"clientMessageId\":\"" + clientMessageId + "\",\"content\":" + jsonString(content) + "}";
    }

    static String jsonString(String value) {
        StringBuilder out = new StringBuilder("\"");
        value.codePoints().forEach(cp -> {
            if (cp == '"' || cp == '\\') {
                out.append('\\').appendCodePoint(cp);
            } else if (cp < 0x20) {
                out.append(String.format("\\u%04x", cp));
            } else {
                out.appendCodePoint(cp);
            }
        });
        return out.append('"').toString();
    }

    /** 실제 포트로 기록을 조회한다. {@code accessToken}이 null이면 비로그인이다. 200이 아니면 실패한다. */
    static String history(int port, long broadcastId, String query, String accessToken) throws Exception {
        return history(port, broadcastId, query, accessToken, HISTORY_LIMIT);
    }

    /** 본문까지 {@code limit} 안에 받지 못하면 요청을 취소하고 실패한다. */
    static String history(int port, long broadcastId, String query, String accessToken, Duration limit)
            throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(
                URI.create("http://localhost:" + port + "/api/v1/broadcasts/" + broadcastId + "/chats" + query));
        if (accessToken != null) {
            request.header("Cookie", AuthCookieNames.ACCESS_TOKEN + "=" + accessToken);
        }
        CompletableFuture<HttpResponse<String>> pending = HttpClient.newHttpClient().sendAsync(request.build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        try {
            HttpResponse<String> response = pending.get(limit.toMillis(), TimeUnit.MILLISECONDS);
            assertThat(response.statusCode()).isEqualTo(200);
            return response.body();
        } finally {
            pending.cancel(true); // 시간 초과·인터럽트로 끝나면 진행 중인 요청도 멈춘다. 이미 끝났으면 아무 일도 없다
        }
    }

    static List<Long> messageIds(String historyBody) {
        List<Number> ids = JsonPath.read(historyBody, "$.items[*].messageId");
        return ids.stream().map(Number::longValue).toList();
    }

    /** 다음 프레임이 요청한 {@code receipt}의 RECEIPT다(CH-D041). */
    static void assertReceipt(RawStompClient client, String receipt) {
        Frame frame = client.next();
        assertThat(frame.command()).isEqualTo("RECEIPT");
        assertThat(frame.header("receipt-id")).isEqualTo(receipt);
        assertThat(frame.body()).isEmpty();
    }

    static void send(RawStompClient client, long broadcastId, String body) {
        client.sendTo("/app/chat/" + broadcastId + "/send", body);
    }

    /** 다음 프레임이 그 방송 Topic의 CHAT_MESSAGE이고 본문이 {@code content}다. */
    static Frame assertChatMessage(RawStompClient client, long broadcastId, String content) {
        return assertChatMessage(client.next(), broadcastId, content);
    }

    static Frame assertChatMessage(Frame frame, long broadcastId, String content) {
        assertThat(frame.command()).isEqualTo("MESSAGE");
        assertThat(frame.header("destination")).isEqualTo("/topic/chat/" + broadcastId);
        assertThat((String) JsonPath.read(frame.body(), "$.type")).isEqualTo(CHAT_MESSAGE);
        assertThat((String) JsonPath.read(frame.body(), "$.data.content")).isEqualTo(content);
        return frame;
    }

    /** 방송 상태 알림이다(CH-D028). data는 broadcastId·status·occurredAt 셋뿐이다. */
    static void assertStatusNotice(Frame frame, long broadcastId, String status, Instant occurredAt) {
        assertNotice(frame, broadcastId, STATUS_CHANGED, occurredAt, "broadcastId", "status", "occurredAt");
        assertThat((String) JsonPath.read(frame.body(), "$.data.status")).isEqualTo(status);
    }

    /** 방송 삭제 알림이다(CH-D030). data는 broadcastId·occurredAt 둘뿐이다. */
    static void assertDeletedNotice(Frame frame, long broadcastId, Instant occurredAt) {
        assertNotice(frame, broadcastId, DELETED, occurredAt, "broadcastId", "occurredAt");
    }

    /** 메시지 삭제 알림이다(CH-D018). data는 broadcastId·messageId 둘뿐이다. */
    static void assertMessageDeleted(Frame frame, long broadcastId, long messageId) {
        assertThat(frame.command()).isEqualTo("MESSAGE");
        assertThat(frame.header("destination")).isEqualTo("/topic/chat/" + broadcastId);
        Map<String, Object> envelope = JsonPath.read(frame.body(), "$");
        assertThat(envelope).containsOnlyKeys("type", "data").containsEntry("type", "MESSAGE_DELETED");
        Map<String, Object> data = JsonPath.read(frame.body(), "$.data");
        assertThat(data).containsOnlyKeys("broadcastId", "messageId");
        assertThat(((Number) data.get("broadcastId")).longValue()).isEqualTo(broadcastId);
        assertThat(((Number) data.get("messageId")).longValue()).isEqualTo(messageId);
    }

    private static void assertNotice(Frame frame, long broadcastId, String type, Instant occurredAt,
                                     String... dataFields) {
        assertThat(frame.command()).isEqualTo("MESSAGE");
        assertThat(frame.header("destination")).isEqualTo("/topic/chat/" + broadcastId);
        Map<String, Object> envelope = JsonPath.read(frame.body(), "$");
        assertThat(envelope).containsOnlyKeys("type", "data").containsEntry("type", type);
        Map<String, Object> data = JsonPath.read(frame.body(), "$.data");
        assertThat(data).containsOnlyKeys(dataFields);
        assertThat(((Number) data.get("broadcastId")).longValue()).isEqualTo(broadcastId);
        assertThat(Instant.parse((String) data.get("occurredAt"))).isEqualTo(occurredAt);
    }

    /**
     * 프레임 {@code count}개를 받아 종류별로 나눈다. 서로 다른 스레드가 보낸 프레임의 도착 순서는 보장되지 않으므로(CH-D029) 순서를 보지
     * 않는다. 종류는 Topic 메시지의 type 또는 {@link #PERSONAL_ERROR}이고, 같은 종류가 두 번 오면 실패한다.
     */
    static Map<String, Frame> receiveByType(RawStompClient client, int count) {
        Map<String, Frame> frames = new HashMap<>();
        for (int i = 0; i < count; i++) {
            Frame frame = client.next();
            assertThat(frame.command()).isEqualTo("MESSAGE");
            String type = ERRORS.equals(frame.header("destination")) ? PERSONAL_ERROR
                    : JsonPath.read(frame.body(), "$.type");
            assertThat(frames.put(type, frame)).as("같은 종류의 프레임이 두 번 왔다: " + type).isNull();
        }
        return frames;
    }

    /** 다음 프레임이 개인 오류 큐의 {@code {code, clientMessageId}}다. 연결은 닫히지 않는다. */
    static void assertPersonalError(RawStompClient client, String code, UUID clientMessageId) {
        assertPersonalError(client.next(), code, clientMessageId);
        assertThat(client.isClosed()).isFalse();
    }

    static void assertPersonalError(Frame frame, String code, UUID clientMessageId) {
        assertThat(frame.command()).isEqualTo("MESSAGE");
        assertThat(frame.header("destination")).isEqualTo(ERRORS);
        assertThat((String) JsonPath.read(frame.body(), "$.code")).isEqualTo(code);
        Object id = JsonPath.read(frame.body(), "$.clientMessageId");
        assertThat(id).isEqualTo(clientMessageId == null ? null : clientMessageId.toString());
        assertThat(frame.body()).doesNotContain("Exception").doesNotContain("SQL").doesNotContain("at com.");
    }

    /** 이 호출 뒤 처음 끝나는 전송 처리({@link ChatSendService#send}) 한 건의 결과나 예외로 완료된다. {@code sends}는 spy다. */
    static CompletableFuture<ChatSendResult> nextSendResult(ChatSendService sends) {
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

    static void assertNothing(RawStompClient client) {
        assertThat(client.poll(Duration.ofMillis(700))).isNull();
    }

    static void assertErrorAndClosed(RawStompClient client, String code) {
        Frame error = client.next();
        assertThat(error.command()).isEqualTo("ERROR");
        assertThat(error.header("message")).isEqualTo(code);
        assertThat(error.body()).isEmpty();
        assertThat(client.awaitClose()).isEqualTo(PROTOCOL_ERROR);
    }
}
