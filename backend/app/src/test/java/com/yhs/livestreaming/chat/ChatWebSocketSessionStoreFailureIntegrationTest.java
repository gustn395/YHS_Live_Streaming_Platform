package com.yhs.livestreaming.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.global.auth.AuthCookieNames;
import com.yhs.livestreaming.global.security.jwt.AccessTokenIssuer;
import com.yhs.livestreaming.member.app.session.LoginSessionStore;
import com.yhs.livestreaming.member.app.session.NewLoginSession;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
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
import org.testcontainers.containers.GenericContainer;
import testsupport.AppIntegrationTest;
import testsupport.RawStompClient;
import testsupport.RawStompClient.Frame;

/**
 * CH-T011(저장소 장애 몫): 로그인 연결이 맺어진 뒤 세션 저장소(Redis)를 쓸 수 없으면 SEND를 거부하고 연결을 끊는다(CH-D016 (2),
 * fail-closed). CH-T006(저장소 장애 몫): 장애 중에 Access 쿠키로 연결하면 비로그인 읽기 연결로 계속한다(G-D018). 이 클래스는 짧은 Redis 시간 제한으로 자기 컨텍스트·Redis 컨테이너를 따로 쓰고, 컨테이너를 일시정지해 실제 장애를 만든다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.data.redis.timeout=500ms",
        "spring.data.redis.connect-timeout=300ms"})
@AppIntegrationTest
class ChatWebSocketSessionStoreFailureIntegrationTest {

    private static final String SID = "WsStoreFailAbCdEfGhIjKlMnOpQrStUvWxYz012345";

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private AccessTokenIssuer issuer;

    @Autowired
    private LoginSessionStore sessions;

    @Autowired
    private GenericContainer<?> redisContainer;

    @Autowired
    private SimpMessagingTemplate broker;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private ApplicationContext context;

    private RawStompClient client;
    private boolean paused;

    @AfterEach
    void cleanUp() {
        if (paused) {
            redisContainer.getDockerClient().unpauseContainerCmd(redisContainer.getContainerId()).exec();
        }
        if (client != null) {
            client.abort();
        }
        redis.delete(redis.keys("auth:*")); // 테스트마다 같은 세션 ID를 쓰므로 다음 테스트의 생성이 충돌하지 않게 지운다
        jdbc.update("DELETE FROM broadcasts");
        jdbc.update("DELETE FROM members");
    }

    @Test
    void sendDuringSessionStoreOutageIsRejectedAndClosed() throws Exception {
        long member = jdbc.queryForObject("INSERT INTO members (username, password_hash, email, email_verified, "
                + "nickname, role, account_type, account_status, created_at, updated_at) VALUES ('sender01', 'x', "
                + "'sender01@example.com', true, 'sender01', 'USER', 'LOCAL', 'ACTIVE', now(), now()) RETURNING id",
                Long.class);
        Instant expiresAt = Instant.now().plus(Duration.ofDays(1));
        assertThat(sessions.create(new NewLoginSession(SID, member, "e".repeat(64), expiresAt)))
                .isEqualTo(LoginSessionStore.CreateResult.CREATED);
        String access = issuer.issue(member, "USER", SID, expiresAt).value();
        String csrf = issueCsrf();
        client = RawStompClient.open(port, ChatWebSocketIntegrationTest.ORIGIN,
                "XSRF-TOKEN=" + csrf + "; " + AuthCookieNames.ACCESS_TOKEN + "=" + access).connect(csrf);
        assertThat(client.next().command()).isEqualTo("CONNECTED");

        redisContainer.getDockerClient().pauseContainerCmd(redisContainer.getContainerId()).exec();
        paused = true;
        client.sendTo("/app/chat/1/send", "{}");

        Frame error = client.next();
        assertThat(error.command()).isEqualTo("ERROR");
        assertThat(error.header("message")).isEqualTo("AUTH_SESSION_STORE_UNAVAILABLE");
        assertThat(error.body()).isEmpty();
        assertThat(client.awaitClose()).isEqualTo(1002);
    }

    @Test
    void handshakeDuringSessionStoreOutageContinuesAsAnonymousReadConnection() throws Exception {
        long member = jdbc.queryForObject("INSERT INTO members (username, password_hash, email, email_verified, "
                + "nickname, role, account_type, account_status, created_at, updated_at) VALUES ('reader01', 'x', "
                + "'reader01@example.com', true, 'reader01', 'USER', 'LOCAL', 'ACTIVE', now(), now()) RETURNING id",
                Long.class);
        long broadcast = jdbc.queryForObject("INSERT INTO broadcasts (owner_id, title, stream_path_id, status, "
                + "active_stream_session_id, started_at, version, created_at, updated_at) VALUES (?, '방송', ?, 'LIVE', "
                + "gen_random_uuid(), now(), 0, now(), now()) RETURNING id", Long.class, member, "f".repeat(32));
        Instant expiresAt = Instant.now().plus(Duration.ofDays(1));
        assertThat(sessions.create(new NewLoginSession(SID, member, "e".repeat(64), expiresAt)))
                .isEqualTo(LoginSessionStore.CreateResult.CREATED);
        String access = issuer.issue(member, "USER", SID, expiresAt).value();
        String csrf = issueCsrf();

        redisContainer.getDockerClient().pauseContainerCmd(redisContainer.getContainerId()).exec();
        paused = true;
        client = RawStompClient.open(port, ChatWebSocketIntegrationTest.ORIGIN,
                "XSRF-TOKEN=" + csrf + "; " + AuthCookieNames.ACCESS_TOKEN + "=" + access).connect(csrf);
        assertThat(client.next().command()).isEqualTo("CONNECTED");
        client.subscribe("s-1", "/topic/chat/" + broadcast);

        // 구독이 브로커 registry에 등록될 때까지 기다린 뒤 한 번만 보낸다(늦게 온 MESSAGE가 아래 ERROR 자리에 남지 않게)
        SimpMessageHeaderAccessor accessor = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
        accessor.setDestination("/topic/chat/" + broadcast);
        Message<byte[]> probe = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
        SimpleBrokerMessageHandler handler = context.getBean(SimpleBrokerMessageHandler.class);
        Instant limit = Instant.now().plusSeconds(5);
        while (handler.getSubscriptionRegistry().findSubscriptions(probe).isEmpty() && Instant.now().isBefore(limit)) {
            Thread.sleep(50);
        }
        assertThat(handler.getSubscriptionRegistry().findSubscriptions(probe)).as("구독 등록").isNotEmpty();
        broker.convertAndSend("/topic/chat/" + broadcast, (Object) "{\"type\":\"PING\"}");
        Frame message = client.poll(Duration.ofSeconds(5));
        assertThat(message).as("Topic 메시지").isNotNull();
        assertThat(message.command()).isEqualTo("MESSAGE");

        client.sendTo("/app/chat/" + broadcast + "/send", "{}"); // 비로그인 연결이므로 전송은 거부된다
        Frame error = client.next();
        assertThat(error.header("message")).isEqualTo("AUTH_UNAUTHENTICATED");
        assertThat(client.awaitClose()).isEqualTo(1002);
    }

    private String issueCsrf() throws Exception {
        return RawStompClient.issueCsrf(port);
    }
}
