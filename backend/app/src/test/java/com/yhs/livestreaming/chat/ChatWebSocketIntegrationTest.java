package com.yhs.livestreaming.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.global.auth.AuthCookieNames;
import com.yhs.livestreaming.global.auth.LoginSessionStatus;
import com.yhs.livestreaming.global.auth.LoginSessionVerifier;
import com.yhs.livestreaming.global.security.jwt.AccessTokenIssuer;
import com.yhs.livestreaming.member.app.session.LoginSessionStore;
import com.yhs.livestreaming.member.app.session.NewLoginSession;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.broker.SimpleBrokerMessageHandler;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.messaging.support.AbstractMessageChannel;
import testsupport.AppIntegrationTest;
import testsupport.RawStompClient;
import testsupport.RawStompClient.Frame;
import testsupport.RawStompClient.HandshakeRejected;

/**
 * 실제 포트 WebSocket/STOMP 연결·인증·인가(CH-D015~CH-D017, CH-D019 (2)). 실제 보안 필터 체인·Access 쿠키·Redis 로그인 세션·
 * PostgreSQL로 CH-T012(실제 포트 연결)를 이루는 항목을 검증한다: 핸드셰이크 Origin·CONNECT CSRF(CH-T010), 비로그인 읽기 연결·
 * 구독 정리(CH-T006), 비로그인 SEND 거부(CH-T007), Destination·명령 인가(CH-T009), 세션 폐기·토큰 만료 뒤 SEND(CH-T011),
 * 재연결 인증(CH-T026). 오류 code·종료는 stomp-protocol.md 4장(CH-T036)과 맞춘다. 거부는 code만 담은 ERROR 프레임을 받는 것과
 * 서버가 연결을 실제로 닫는 것을 따로 확인한다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AppIntegrationTest
class ChatWebSocketIntegrationTest {

    static final String ORIGIN = "https://app.test";
    private static final int PROTOCOL_ERROR = 1002;
    private static final String SID = "WsChatSessionAbCdEfGhIjKlMnOpQrStUvWxYz0123";

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private AccessTokenIssuer issuer;

    @Autowired
    private LoginSessionStore sessions;

    @Autowired
    private LoginSessionVerifier sessionVerifier;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private SimpMessagingTemplate broker;

    @Autowired
    private ApplicationContext context;

    private final List<RawStompClient> clients = new java.util.ArrayList<>();
    private int pathSeq;

    @AfterEach
    void cleanUp() {
        clients.forEach(RawStompClient::abort);
        redis.delete(redis.keys("auth:*"));
        jdbc.update("DELETE FROM broadcasts");
        jdbc.update("DELETE FROM members");
    }

    // ---- 준비 ----

    private long insertMember(String username) {
        return jdbc.queryForObject("INSERT INTO members (username, password_hash, email, email_verified, nickname, role, "
                + "account_type, account_status, created_at, updated_at) VALUES (?, 'x', ?, true, ?, 'USER', 'LOCAL', "
                + "'ACTIVE', now(), now()) RETURNING id", Long.class, username, username + "@example.com", username);
    }

    private long insertBroadcast(long ownerId, String status, boolean deleted) {
        return jdbc.queryForObject("""
                INSERT INTO broadcasts (owner_id, title, description, stream_path_id, status, active_stream_session_id,
                    started_at, ended_at, deleted_at, version, created_at, updated_at)
                SELECT ?, '방송', '설명', ?, s, CASE WHEN s = 'READY' THEN NULL ELSE gen_random_uuid() END,
                       CASE WHEN s = 'READY' THEN NULL ELSE t END,
                       CASE WHEN s = 'ENDED' THEN t + interval '1 second' END,
                       CASE WHEN ? THEN now() END,
                       0, now(), now()
                FROM (SELECT ?::varchar AS s, now() - interval '1 hour' AS t) x
                RETURNING id
                """, Long.class, ownerId, String.format("%032d", ++pathSeq), deleted, status);
    }

    private long liveBroadcast() {
        return insertBroadcast(insertMember("owner" + (pathSeq + 1)), "LIVE", false);
    }

    private String issueCsrf() throws Exception {
        return RawStompClient.issueCsrf(port);
    }

    private String accessToken(long memberId, Instant sessionExpiresAt) {
        sessions.create(new NewLoginSession(SID, memberId, "c".repeat(64), sessionExpiresAt));
        return issuer.issue(memberId, "USER", SID, sessionExpiresAt).value();
    }

    /** 로그인 세션은 하루 유효하게 두고 Access Token만 {@code tokenExpiresAt}에 만료되게 발급한다(세션 폐기와 만료를 따로 본다). */
    private String shortLivedAccessToken(long memberId, Instant tokenExpiresAt) {
        sessions.create(new NewLoginSession(SID, memberId, "c".repeat(64), Instant.now().plus(Duration.ofDays(1))));
        return issuer.issue(memberId, "USER", SID, tokenExpiresAt).value();
    }

    private static void waitPast(Instant instant) throws InterruptedException {
        while (!Instant.now().isAfter(instant.plusMillis(1100))) { // exp는 초 단위로 잘리므로 1초 넘게 기다린다
            Thread.sleep(100);
        }
    }

    private RawStompClient open(String origin, String cookie) {
        RawStompClient client = RawStompClient.open(port, origin, cookie);
        clients.add(client);
        return client;
    }

    /** 비로그인 읽기 연결: 핸드셰이크 + CONNECT까지. */
    private RawStompClient anonymousConnected() throws Exception {
        String csrf = issueCsrf();
        RawStompClient client = open(ORIGIN, "XSRF-TOKEN=" + csrf).connect(csrf);
        assertThat(client.next().command()).isEqualTo("CONNECTED");
        return client;
    }

    /** 로그인 연결: Access 쿠키로 핸드셰이크 + CONNECT까지. */
    private RawStompClient memberConnected(String accessToken) throws Exception {
        String csrf = issueCsrf();
        RawStompClient client = open(ORIGIN, "XSRF-TOKEN=" + csrf + "; " + AuthCookieNames.ACCESS_TOKEN + "=" + accessToken)
                .connect(csrf);
        assertThat(client.next().command()).isEqualTo("CONNECTED");
        return client;
    }

    private static void assertErrorAndClosed(RawStompClient client, String code) {
        Frame error = client.next();
        assertThat(error.command()).isEqualTo("ERROR");
        assertThat(error.header("message")).isEqualTo(code);
        assertThat(error.body()).isEmpty();
        assertThat(client.awaitClose()).isEqualTo(PROTOCOL_ERROR);
    }

    /**
     * 구독이 실제로 등록됐는지: 브로커 구독 registry에 등록될 때까지 기다린 뒤 Topic에 메시지를 한 번만 보내고, 다음 프레임이 그
     * MESSAGE여야 한다. 한 번만 보내므로 늦게 도착한 MESSAGE가 뒤의 ERROR 검증 자리에 남지 않는다.
     */
    private void assertReceivesTopicMessage(RawStompClient client, long broadcastId) throws InterruptedException {
        awaitSubscriptions(broadcastId, true);

        broker.convertAndSend("/topic/chat/" + broadcastId, (Object) "{\"type\":\"PING\"}");
        Frame frame = client.poll(Duration.ofSeconds(5));
        assertThat(frame).as("Topic 메시지").isNotNull();
        assertThat(frame.command()).isEqualTo("MESSAGE");
        assertThat(frame.header("destination")).isEqualTo("/topic/chat/" + broadcastId);
    }

    private static Message<byte[]> topicProbe(long broadcastId) {
        SimpMessageHeaderAccessor accessor = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
        accessor.setDestination("/topic/chat/" + broadcastId);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    // ---- 핸드셰이크 Origin (CH-T010) ----

    @Test
    void allowedOriginUpgrades() {
        RawStompClient client = open(ORIGIN, null);

        assertThat(client.isClosed()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "https://evil.test", "https://app.test:8443", "http://app.test"})
    void originOutsideAllowListIsRejected(String origin) {
        assertThatThrownBy(() -> open(origin, null))
                .isInstanceOfSatisfying(HandshakeRejected.class, ex -> assertThat(ex.status()).isEqualTo(403));
    }

    @Test
    void sameOriginNotInAllowListIsRejected() { // Spring 기본 동작(같은 출처 통과)에 기대지 않는다
        assertThatThrownBy(() -> open("http://localhost:" + port, null))
                .isInstanceOfSatisfying(HandshakeRejected.class, ex -> assertThat(ex.status()).isEqualTo(403));
    }

    @Test
    void missingOriginIsRejected() {
        assertThatThrownBy(() -> open(null, null))
                .isInstanceOfSatisfying(HandshakeRejected.class, ex -> assertThat(ex.status()).isEqualTo(403));
    }

    // ---- CONNECT CSRF (CH-T010) ----

    @Test
    void connectWithCookieRawTokenSucceeds() throws Exception {
        anonymousConnected();
    }

    @Test
    void connectWithoutCsrfHeaderIsRejectedAndClosed() throws Exception {
        String csrf = issueCsrf();
        RawStompClient client = open(ORIGIN, "XSRF-TOKEN=" + csrf).connect(null);

        assertErrorAndClosed(client, "AUTH_CSRF_INVALID");
    }

    @Test
    void connectWithWrongCsrfTokenIsRejectedAndClosed() throws Exception {
        String csrf = issueCsrf();
        RawStompClient client = open(ORIGIN, "XSRF-TOKEN=" + csrf).connect(issueCsrf());

        assertErrorAndClosed(client, "AUTH_CSRF_INVALID");
    }

    @Test
    void subscribeBeforeConnectIsRejectedAndClosed() { // CSRF 검증을 거치지 않은 SUBSCRIBE
        long broadcast = liveBroadcast();
        RawStompClient client = open(ORIGIN, null).subscribe("s-1", "/topic/chat/" + broadcast);

        assertErrorAndClosed(client, "AUTH_ACCESS_DENIED");
    }

    @Test
    void sendBeforeConnectIsRejectedAndClosed() { // CSRF 검증을 거치지 않은 SEND
        long member = insertMember("sender01");
        long broadcast = liveBroadcast();
        String token = accessToken(member, Instant.now().plus(Duration.ofDays(1)));
        RawStompClient client = open(ORIGIN, AuthCookieNames.ACCESS_TOKEN + "=" + token)
                .sendTo("/app/chat/" + broadcast + "/send", "{}");

        assertErrorAndClosed(client, "AUTH_ACCESS_DENIED");
    }

    @Test
    void securityInterceptorsKeepOrderWithRawCsrfInterceptor() {
        AbstractMessageChannel inbound = context.getBean("clientInboundChannel", AbstractMessageChannel.class);
        List<String> names = inbound.getInterceptors().stream().map(i -> i.getClass().getSimpleName()).toList();

        assertThat(names).containsSubsequence(
                "SecurityContextChannelInterceptor", "CsrfChannelInterceptor", "AuthorizationChannelInterceptor");
        assertThat(names).doesNotContain("XorCsrfChannelInterceptor");
    }

    // ---- 비로그인 읽기 연결·구독 대상 (CH-T006, CH-T009) ----

    @Test
    void anonymousConnectionSubscribesAndReceives() throws Exception {
        long broadcast = liveBroadcast();
        RawStompClient client = anonymousConnected().subscribe("s-1", "/topic/chat/" + broadcast);

        assertReceivesTopicMessage(client, broadcast);
    }

    @Test
    void endedBroadcastIsSubscribable() throws Exception { // 상태와 관계없이 있는 방송이면 구독
        long broadcast = insertBroadcast(insertMember("owner-ended"), "ENDED", false);
        RawStompClient client = anonymousConnected().subscribe("s-1", "/topic/chat/" + broadcast);

        assertReceivesTopicMessage(client, broadcast);
    }

    @Test
    void missingBroadcastSubscriptionIsRejectedAndClosed() throws Exception {
        RawStompClient client = anonymousConnected().subscribe("s-1", "/topic/chat/987654321");

        assertErrorAndClosed(client, "AUTH_ACCESS_DENIED");
    }

    @Test
    void deletedBroadcastSubscriptionIsRejectedLikeMissing() throws Exception {
        long broadcast = insertBroadcast(insertMember("owner-del"), "ENDED", true);
        RawStompClient client = anonymousConnected().subscribe("s-1", "/topic/chat/" + broadcast);

        assertErrorAndClosed(client, "AUTH_ACCESS_DENIED");
    }

    @Test
    void unsubscribeRemovesServerSubscription() throws Exception { // CH-T006 구독 정리
        long broadcast = liveBroadcast();
        RawStompClient client = anonymousConnected().subscribe("s-1", "/topic/chat/" + broadcast);
        assertReceivesTopicMessage(client, broadcast);

        client.send("UNSUBSCRIBE", Map.of("id", "s-1"), null);

        assertSubscriptionsCleared(broadcast);
        assertThat(client.isClosed()).isFalse();
    }

    @Test
    void closedConnectionRemovesServerSubscription() throws Exception { // CH-T006 구독 정리
        long broadcast = liveBroadcast();
        RawStompClient client = anonymousConnected().subscribe("s-1", "/topic/chat/" + broadcast);
        assertReceivesTopicMessage(client, broadcast);

        client.abort();

        assertSubscriptionsCleared(broadcast);
    }

    private void assertSubscriptionsCleared(long broadcastId) throws InterruptedException {
        awaitSubscriptions(broadcastId, false);
    }

    /** 브로커 구독 registry에서 그 Topic의 구독이 있음({@code present}) 또는 없음이 될 때까지 최대 5초 기다리고 단언한다. */
    private void awaitSubscriptions(long broadcastId, boolean present) throws InterruptedException {
        Message<byte[]> probe = topicProbe(broadcastId);
        SimpleBrokerMessageHandler handler = context.getBean(SimpleBrokerMessageHandler.class);
        Instant limit = Instant.now().plusSeconds(5);
        while (handler.getSubscriptionRegistry().findSubscriptions(probe).isEmpty() == present
                && Instant.now().isBefore(limit)) {
            Thread.sleep(50);
        }
        assertThat(handler.getSubscriptionRegistry().findSubscriptions(probe).isEmpty())
                .as(present ? "구독 등록" : "구독 정리").isEqualTo(!present);
    }

    // ---- 재연결 인증 (CH-T026) ----

    @Test
    void reconnectWithExpiredAccessCookieBecomesAnonymousReadConnection() throws Exception {
        long member = insertMember("reader01");
        long broadcast = liveBroadcast();
        Instant expiresAt = Instant.now().plusSeconds(2);
        String expired = shortLivedAccessToken(member, expiresAt);
        waitPast(expiresAt);

        assertAnonymousReadConnection(memberConnected(expired), broadcast, expired);
    }

    @Test
    void reconnectWithRevokedSessionBecomesAnonymousReadConnection() throws Exception {
        long member = insertMember("reader01");
        long broadcast = liveBroadcast();
        String access = accessToken(member, Instant.now().plus(Duration.ofDays(1)));
        redis.delete(redis.keys("auth:*"));

        assertAnonymousReadConnection(memberConnected(access), broadcast, access);
    }

    @Test
    void reconnectWithRenewedCookieBecomesMemberConnection() throws Exception {
        long member = insertMember("sender01");
        long broadcast = liveBroadcast();
        Instant firstExpiry = Instant.now().plusSeconds(2);
        RawStompClient first = memberConnected(shortLivedAccessToken(member, firstExpiry));
        waitPast(firstExpiry);
        first.sendTo("/app/chat/" + broadcast + "/send", "{}");
        assertErrorAndClosed(first, "AUTH_UNAUTHENTICATED");

        RawStompClient renewed = memberConnected(issuer.issue(member, "USER", SID,
                Instant.now().plus(Duration.ofDays(1))).value()); // 같은 로그인 세션으로 갱신한 Access 쿠키
        renewed.sendTo("/app/chat/" + broadcast + "/send", "{}").subscribe("s-1", "/topic/chat/" + broadcast);

        assertReceivesTopicMessage(renewed, broadcast);
    }

    /**
     * 핸드셰이크·CONNECT·구독 등록 확인(RECEIPT)·복구 조회(after)는 되고 SEND만 비로그인으로 거부된다. 조회에는 재연결에 쓴 것과 같은
     * Access 쿠키를 싣는다(만료·폐기된 쿠키가 남아 있는 브라우저, CH-W09 몫).
     */
    private void assertAnonymousReadConnection(RawStompClient client, long broadcastId, String accessToken)
            throws Exception {
        client.subscribeWithReceipt("s-1", "/topic/chat/" + broadcastId, "r-1");
        ChatSendFixtures.assertReceipt(client, "r-1");
        assertThat(ChatSendFixtures.messageIds(ChatSendFixtures.history(port, broadcastId, "?after=0", accessToken)))
                .isEmpty();
        assertReceivesTopicMessage(client, broadcastId);
        client.sendTo("/app/chat/" + broadcastId + "/send", "{}");
        assertErrorAndClosed(client, "AUTH_UNAUTHENTICATED");
    }

    // ---- 허용 밖 Destination·명령 (CH-T009) ----

    @ParameterizedTest
    @ValueSource(strings = {"/user/queue/errors", "/topic/chat/0", "/topic/chat/abc", "/app/chat/1/send"})
    void subscribeOutsideAllowListIsRejectedAndClosed(String destination) throws Exception {
        RawStompClient client = anonymousConnected().subscribe("s-1", destination);

        assertErrorAndClosed(client, "AUTH_ACCESS_DENIED");
    }

    @Test
    void subscribeWithoutDestinationIsRejectedAndClosed() throws Exception {
        RawStompClient client = anonymousConnected().subscribe("s-1", null);

        assertErrorAndClosed(client, "AUTH_ACCESS_DENIED");
    }

    @Test
    void unsupportedCommandIsRejectedAndClosed() throws Exception {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("id", "m-1");
        RawStompClient client = anonymousConnected().send("ACK", headers, null);

        assertErrorAndClosed(client, "AUTH_ACCESS_DENIED");
    }

    // ---- SEND (CH-T007, CH-T009, CH-T011) ----

    @Test
    void memberSendPassesAndConnectionStaysOpen() throws Exception {
        long member = insertMember("sender01");
        long broadcast = liveBroadcast();
        RawStompClient client = memberConnected(accessToken(member, Instant.now().plus(Duration.ofDays(1))));

        client.sendTo("/app/chat/" + broadcast + "/send", "{}").subscribe("s-1", "/topic/chat/" + broadcast);

        assertReceivesTopicMessage(client, broadcast);
    }

    @Test
    void anonymousSendIsRejectedAndClosed() throws Exception {
        long broadcast = liveBroadcast();
        RawStompClient client = anonymousConnected().sendTo("/app/chat/" + broadcast + "/send", "{}");

        assertErrorAndClosed(client, "AUTH_UNAUTHENTICATED");
    }

    @Test
    void sendWithoutDestinationIsRejectedAndClosed() throws Exception {
        long member = insertMember("sender01");
        RawStompClient client = memberConnected(accessToken(member, Instant.now().plus(Duration.ofDays(1))));

        client.sendTo(null, "{}");

        assertErrorAndClosed(client, "AUTH_ACCESS_DENIED");
    }

    @Test
    void sendAfterSessionRevokedIsRejectedAndClosed() throws Exception {
        long member = insertMember("sender01");
        long broadcast = liveBroadcast();
        RawStompClient client = memberConnected(accessToken(member, Instant.now().plus(Duration.ofDays(1))));

        redis.delete(redis.keys("auth:*"));
        client.sendTo("/app/chat/" + broadcast + "/send", "{}");

        assertErrorAndClosed(client, "AUTH_UNAUTHENTICATED");
    }

    @Test
    void sendAfterAccessTokenExpiryIsRejectedAndClosed() throws Exception {
        long member = insertMember("sender01");
        long broadcast = liveBroadcast();
        Instant expiresAt = Instant.now().plusSeconds(3);
        RawStompClient client = memberConnected(shortLivedAccessToken(member, expiresAt));

        waitPast(expiresAt);
        assertThat(sessionVerifier.verify(SID, member)).isEqualTo(LoginSessionStatus.ACTIVE); // 세션은 살아 있고 토큰만 만료됐다
        client.sendTo("/app/chat/" + broadcast + "/send", "{}");

        assertErrorAndClosed(client, "AUTH_UNAUTHENTICATED");
    }

    @Test
    void connectionWithoutSendIsNotRevalidated() throws Exception { // CH-D016 (4)
        long member = insertMember("reader01");
        long broadcast = liveBroadcast();
        RawStompClient client = memberConnected(accessToken(member, Instant.now().plus(Duration.ofDays(1))));
        client.subscribe("s-1", "/topic/chat/" + broadcast);

        redis.delete(redis.keys("auth:*"));

        assertReceivesTopicMessage(client, broadcast);
    }
}
