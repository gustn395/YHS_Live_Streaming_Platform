package com.yhs.livestreaming.chat;

import static com.yhs.livestreaming.chat.ChatSendFixtures.assertChatMessage;
import static com.yhs.livestreaming.chat.ChatSendFixtures.assertNothing;
import static com.yhs.livestreaming.chat.ChatSendFixtures.assertPersonalError;
import static com.yhs.livestreaming.chat.ChatSendFixtures.body;
import static com.yhs.livestreaming.chat.ChatSendFixtures.send;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.jayway.jsonpath.JsonPath;
import com.yhs.livestreaming.chat.app.ChatSendRateLimiter;
import com.yhs.livestreaming.chat.app.ChatSendService;
import com.yhs.livestreaming.global.auth.AuthCookieNames;
import com.yhs.livestreaming.global.security.jwt.AccessTokenIssuer;
import com.yhs.livestreaming.member.app.session.LoginSessionStore;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import testsupport.AppIntegrationTest;
import testsupport.RawStompClient;
import testsupport.RawStompClient.Frame;

/**
 * 회원 단위 전송 제한을 실제 포트 서버·Access 쿠키·Redis·PostgreSQL로 확인한다(CH-T020 CH-W06 몫, CH-D025~CH-D027).
 *
 * <p>한도는 기본값이 아닌 값(짧은 창 3건/5초, 긴 창 4건/60초)을 설정으로 넣어 설정값이 실제 판정에 쓰이는지 함께 본다(CH-T020 (9), ④ DQ2).
 * 기본값 바인딩은 {@code ChatRateLimitPropertiesTest}, 경계·TTL·덮어쓰기는 chat 모듈의 Redis 테스트가 맡는다. 테스트마다 새 회원을 쓰므로
 * 회원 키가 겹치지 않는다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "chat.rate-limit.short.limit=3", "chat.rate-limit.short.window=5s",
        "chat.rate-limit.long.limit=4", "chat.rate-limit.long.window=60s"})
@AppIntegrationTest
class ChatSendRateLimitIntegrationTest {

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

    @MockitoSpyBean
    private ChatSendRateLimiter limiter;

    private ChatSendFixtures f;
    /** 끊은 연결 뒤에 새로 연결할 때 쓰는 준비 도구(앞 연결의 구독 수를 기다리지 않게 따로 센다). */
    private ChatSendFixtures relogin;
    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void setUp() {
        f = new ChatSendFixtures(port, jdbc, issuer, sessions, context);
        logs = new ListAppender<>();
        logs.start();
        ((Logger) LoggerFactory.getLogger(ChatSendService.class)).addAppender(logs);
    }

    @AfterEach
    void cleanUp() {
        ((Logger) LoggerFactory.getLogger(ChatSendService.class)).detachAppender(logs);
        reset(limiter);
        if (relogin != null) {
            relogin.cleanUp();
        }
        f.cleanUp();
        redis.delete(redis.keys("auth:*"));
        redis.delete(redis.keys("chat:send-rate:*"));
    }

    private static void sendOk(RawStompClient client, long broadcastId, String content) {
        sendOk(client, broadcastId, UUID.randomUUID(), content);
    }

    private static void sendOk(RawStompClient client, long broadcastId, UUID key, String content) {
        send(client, broadcastId, body(key, content));
        assertChatMessage(client, broadcastId, content);
    }

    // ---- 초과 (CH-T020 (1), 설정값 적용 (9)) ----

    @Test
    void overShortLimitIsPersonalErrorNotSavedNotPropagatedAndConnectionStays() throws Exception {
        long sender = f.member("rate01");
        long broadcast = f.liveBroadcast();
        RawStompClient client = f.memberReady(f.accessToken(sender), broadcast);
        RawStompClient viewer = f.anonymousReady(broadcast);
        List<UUID> keys = List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());

        // 응답을 기다리지 않고 4건을 한꺼번에 보낸다. 기본값(2건)이었다면 2건만 저장된다
        keys.forEach(key -> send(client, broadcast, body(key, "m")));

        List<Frame> frames = drain(client);
        assertThat(frames).filteredOn(frame -> frame.header("destination").startsWith("/topic/")).hasSize(3);
        assertThat(frames).filteredOn(frame -> ChatSendFixtures.ERRORS.equals(frame.header("destination")))
                .singleElement().satisfies(error -> {
                    assertThat((String) JsonPath.read(error.body(), "$.code")).isEqualTo("COMMON_TOO_MANY_REQUESTS");
                    assertThat(keys).contains(UUID.fromString(JsonPath.read(error.body(), "$.clientMessageId")));
                });
        assertThat(drain(viewer)).hasSize(3);
        assertThat(f.messageCount(broadcast)).isEqualTo(3);
        assertThat(client.isClosed()).isFalse();
    }

    /** 1.5초 동안 더 오지 않을 때까지 받은 프레임. */
    private static List<Frame> drain(RawStompClient client) {
        List<Frame> frames = new ArrayList<>();
        for (Frame frame = client.poll(Duration.ofMillis(1_500)); frame != null;
             frame = client.poll(Duration.ofMillis(1_500))) {
            assertThat(frame.command()).isEqualTo("MESSAGE");
            frames.add(frame);
        }
        return frames;
    }

    // ---- 여러 연결·여러 방송 합산 (CH-T020 (3)) ----

    @Test
    void connectionsAndBroadcastsOfOneMemberShareOneLongLimit() throws Exception {
        long sender = f.member("rate02");
        long first = f.liveBroadcast();
        long second = f.liveBroadcast();
        RawStompClient a = f.memberReady(f.accessToken(sender), first);
        RawStompClient b = f.memberReady(f.accessToken(sender), second);

        sendOk(a, first, "a1");
        sendOk(b, second, "b1");
        Thread.sleep(5_100); // 짧은 창(5초)을 지나 긴 창만 남긴다
        sendOk(a, first, "a2");
        sendOk(b, second, "b2");

        UUID over = UUID.randomUUID();
        send(a, first, body(over, "다섯째"));
        assertPersonalError(a, "COMMON_TOO_MANY_REQUESTS", over);
        assertNothing(b); // 오류 큐를 구독한 같은 회원의 다른 연결에는 가지 않는다
        assertThat(f.totalMessages()).isEqualTo(4);
        assertThat(redis.opsForZSet().zCard("chat:send-rate:" + sender)).isEqualTo(4);
    }

    @Test
    void concurrentSendsFromSeveralConnectionsCannotExceedTheLimit() throws Exception {
        long sender = f.member("rate03");
        long broadcast = f.liveBroadcast();
        String token = f.accessToken(sender);
        List<RawStompClient> clients = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            clients.add(f.memberReady(token, broadcast));
        }

        for (int round = 0; round < 3; round++) { // 연결마다 응답을 기다리지 않고 한꺼번에 보낸다(9건)
            for (RawStompClient client : clients) {
                send(client, broadcast, body(UUID.randomUUID(), "동시"));
            }
        }

        int errors = 0;
        for (RawStompClient client : clients) {
            List<Frame> frames = drain(client);
            assertThat(frames).filteredOn(frame -> frame.header("destination").startsWith("/topic/")).hasSize(3);
            for (Frame frame : frames) {
                if (ChatSendFixtures.ERRORS.equals(frame.header("destination"))) {
                    assertThat((String) JsonPath.read(frame.body(), "$.code")).isEqualTo("COMMON_TOO_MANY_REQUESTS");
                    errors++;
                }
            }
        }
        assertThat(f.messageCount(broadcast)).isEqualTo(3);
        assertThat(errors).isEqualTo(6);
    }

    // ---- 차감 범위 (CH-T020 (5)) ----

    @Test
    void invalidInputIsNotCountedButRetriesAndStateRejectionsAre() throws Exception {
        long sender = f.member("rate04");
        long live = f.liveBroadcast();
        long ended = f.broadcast("ENDED", false);
        String rateKey = "chat:send-rate:" + sender;
        RawStompClient client = f.memberReady(f.accessToken(sender), live);

        for (int i = 0; i < 4; i++) { // 형식 오류·본문 규칙 위반은 세지 않는다
            send(client, live, i % 2 == 0 ? "{not json" : body(UUID.randomUUID(), "   "));
            assertThat((String) JsonPath.read(client.next().body(), "$.code")).isEqualTo("COMMON_INVALID_INPUT");
        }
        assertThat(redis.opsForZSet().zCard(rateKey)).isZero();

        UUID key = UUID.randomUUID();
        sendOk(client, live, key, "원본");                     // 1: 저장
        send(client, live, body(key, "원본"));                 // 2: 재전송(조용한 성공)도 센다
        UUID toEnded = UUID.randomUUID();
        send(client, ended, body(toEnded, "종료 방송"));       // 3: 상태 거부도 센다
        assertPersonalError(client, "CHAT_BROADCAST_NOT_LIVE", toEnded);
        awaitCount(rateKey, 3);
        assertNothing(client);                                  // 재전송은 오류·재전파가 없다

        Thread.sleep(5_100); // 짧은 창을 지나 긴 창(4건)만으로 판정한다
        sendOk(client, live, UUID.randomUUID(), "넷째");        // 4
        send(client, live, body(key, "원본"));                 // 긴 창 초과: 제한을 넘은 재전송은 조용한 성공이 아니다
        assertPersonalError(client, "COMMON_TOO_MANY_REQUESTS", key);
        assertThat(f.messageCount(live)).isEqualTo(2);
    }

    private void awaitCount(String rateKey, long expected) throws InterruptedException {
        Instant limit = Instant.now().plusSeconds(5);
        while (redis.opsForZSet().zCard(rateKey) < expected && Instant.now().isBefore(limit)) {
            Thread.sleep(20);
        }
        assertThat(redis.opsForZSet().zCard(rateKey)).isEqualTo(expected);
    }

    // ---- 로그아웃·연결 종료 (CH-T020 (8)) ----

    @Test
    void logoutAndDisconnectDoNotResetTheLimit() throws Exception {
        long sender = f.member("rate05");
        long broadcast = f.liveBroadcast();
        String token = f.accessToken(sender);
        RawStompClient client = f.memberReady(token, broadcast);
        for (int i = 1; i <= 3; i++) {
            sendOk(client, broadcast, "m" + i);
        }
        Thread.sleep(5_100); // 긴 창(4건)을 채워 다시 로그인한 뒤의 판정이 시간에 기대지 않게 한다
        sendOk(client, broadcast, "m4");
        client.abort();
        assertThat(logout(token)).isEqualTo(204);
        assertThat(redis.hasKey("chat:send-rate:" + sender)).isTrue();

        relogin = new ChatSendFixtures(port, jdbc, issuer, sessions, context);
        RawStompClient again = relogin.memberReady(relogin.accessToken(sender), broadcast);
        UUID over = UUID.randomUUID();
        send(again, broadcast, body(over, "다시 로그인"));

        assertPersonalError(again, "COMMON_TOO_MANY_REQUESTS", over);
        assertThat(f.messageCount(broadcast)).isEqualTo(4);
    }

    private int logout(String accessToken) throws Exception {
        String csrf = RawStompClient.issueCsrf(port);
        HttpResponse<Void> response = HttpClient.newHttpClient().send(HttpRequest.newBuilder(
                        URI.create("http://localhost:" + port + "/api/v1/auth/logout"))
                .header("Cookie", "XSRF-TOKEN=" + csrf + "; " + AuthCookieNames.ACCESS_TOKEN + "=" + accessToken)
                .header("X-XSRF-TOKEN", csrf)
                .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.discarding());
        return response.statusCode();
    }

    // ---- 트랜잭션·저장 잠금 밖 (CH-T020 (6)) ----

    @Test
    void redisCallHappensWithoutTransactionOrStorageLock() throws Exception {
        long sender = f.member("rate06");
        long broadcast = f.liveBroadcast();
        RawStompClient client = f.memberReady(f.accessToken(sender), broadcast);
        AtomicReference<String> observed = new AtomicReference<>();
        doAnswer(call -> {
            Long held = jdbc.queryForObject("SELECT count(*) FROM pg_locks WHERE locktype = 'advisory' AND classid = ? "
                    + "AND objid = ?", Long.class, CHAT_LOCK_CLASS_ID, broadcast);
            observed.set("tx=" + TransactionSynchronizationManager.isActualTransactionActive() + ",locks=" + held);
            return call.callRealMethod();
        }).when(limiter).tryAcquire(anyLong());

        sendOk(client, broadcast, "잠금 밖");

        assertThat(observed.get()).isEqualTo("tx=false,locks=0");
    }

    // ---- 확인 불가 (CH-T020 (7), CH-D027 (2)~(4)) ----

    @Test
    void redisFailureOnlyInRateLimitStepIsFailClosedPersonalErrorWithoutRetry() throws Exception {
        long sender = f.member("rate07");
        long broadcast = f.liveBroadcast();
        String token = f.accessToken(sender);
        RawStompClient client = f.memberReady(token, broadcast);
        ListAppender<ILoggingEvent> everyLog = new ListAppender<>();
        everyLog.start();
        Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        root.addAppender(everyLog);
        // 세션 검증(같은 Redis)은 그대로 되고, 전송 제한 스크립트만 실패하게 키를 다른 자료형으로 만든다(WRONGTYPE)
        redis.opsForValue().set("chat:send-rate:" + sender, "not-a-zset");
        UUID key = UUID.randomUUID();

        send(client, broadcast, body(key, "비밀본문"));

        try {
            assertPersonalError(client, "COMMON_RATE_LIMIT_UNAVAILABLE", key);
        } finally {
            root.detachAppender(everyLog);
        }
        // 다른 로거에도 본문·토큰·로그인 세션 ID(준비 도구의 "WsSend…")·Redis 오류 원문이 남지 않는다
        assertThat(List.copyOf(everyLog.list)).allSatisfy(event -> assertThat(event.getFormattedMessage())
                .doesNotContain("비밀본문").doesNotContain(token).doesNotContain("WsSend").doesNotContain("WRONGTYPE"));
        assertThat(f.messageCount(broadcast)).isZero();
        assertThat(client.isClosed()).isFalse();
        verify(limiter, times(1)).tryAcquire(sender);
        assertThat(logs.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            assertThat(event.getFormattedMessage()).contains("memberId=" + sender).contains("broadcastId=" + broadcast)
                    .doesNotContain("비밀본문").doesNotContain(key.toString()).doesNotContain("WRONGTYPE")
                    .doesNotContain("ZREMRANGEBYSCORE").doesNotContain("EVAL").doesNotContain("auth:");
            assertThat(event.getThrowableProxy()).isNull();
        });
    }
}
