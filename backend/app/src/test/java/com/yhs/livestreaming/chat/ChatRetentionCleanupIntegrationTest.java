package com.yhs.livestreaming.chat;

import static com.yhs.livestreaming.chat.ChatSendFixtures.assertNothing;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;

import com.yhs.livestreaming.chat.app.ChatMessageRepository;
import com.yhs.livestreaming.chat.app.ChatRetentionCleanupProperties;
import com.yhs.livestreaming.chat.app.ChatRetentionCleanupService;
import com.yhs.livestreaming.chat.app.ChatRetentionProperties;
import com.yhs.livestreaming.global.auth.AuthCookieNames;
import com.yhs.livestreaming.global.security.jwt.AccessTokenIssuer;
import com.yhs.livestreaming.member.app.session.LoginSessionStore;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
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
import org.springframework.test.util.AopTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import testsupport.AppIntegrationTest;
import testsupport.RawStompClient;

/**
 * 만료 삭제의 앱 통합 동작: 삭제된 방송의 메시지(CH-D051 (4), CH-T028), 채팅 외 데이터 보존(CH-T029), 논리 삭제와의 경쟁(CH-D053,
 * CH-T029). 자동 실행은 테스트 프로필에서 끄고 서비스를 직접 부른다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AppIntegrationTest
class ChatRetentionCleanupIntegrationTest {

    private static final Duration RETENTION = Duration.ofDays(30);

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
    private ChatRetentionCleanupService cleanup;
    @Autowired
    private ChatRetentionProperties retention;
    @Autowired
    private ChatRetentionCleanupProperties properties;
    @Autowired
    private PlatformTransactionManager transactions;
    @MockitoSpyBean
    private ChatMessageRepository messages;

    private ChatSendFixtures f;

    @BeforeEach
    void setUp() {
        f = new ChatSendFixtures(port, jdbc, issuer, sessions, context);
    }

    @AfterEach
    void cleanUp() {
        reset(spiedMessages());
        f.cleanUp();
        redis.delete(redis.keys("auth:*"));
    }

    /** 트랜잭션 프록시 안쪽의 대역. 프록시에 스텁을 걸면 그 호출이 MANDATORY 검사에 걸린다. */
    private ChatMessageRepository spiedMessages() {
        return AopTestUtils.getUltimateTargetObject(messages);
    }

    private long message(long broadcastId, long senderId, Duration age) {
        return jdbc.queryForObject("INSERT INTO chat_messages (broadcast_id, sender_id, client_message_id, message_type, "
                + "content, created_at) VALUES (?, ?, ?, 'TEXT', '본문', ?) RETURNING id", Long.class, broadcastId,
                senderId, UUID.randomUUID(), Timestamp.from(Instant.now().minus(age)));
    }

    private List<Long> messageIds() {
        return jdbc.queryForList("SELECT id FROM chat_messages ORDER BY id", Long.class);
    }

    private HttpResponse<String> delete(String token, long broadcastId, long messageId) throws Exception {
        String csrf = RawStompClient.issueCsrf(port);
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://localhost:" + port
                        + "/api/v1/broadcasts/" + broadcastId + "/chats/" + messageId))
                .header("Cookie", "XSRF-TOKEN=" + csrf + "; " + AuthCookieNames.ACCESS_TOKEN + "=" + token)
                .header("X-XSRF-TOKEN", csrf).timeout(Duration.ofSeconds(20)).DELETE().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void deletesExpiredMessagesOfAnyBroadcastAndNothingElse() {
        long live = f.liveBroadcast();
        long deleted = f.broadcast("ENDED", true);
        long sender = f.member("ret01");
        message(live, sender, RETENTION.plusDays(1));
        message(deleted, sender, RETENTION.plusDays(1));
        long freshLive = message(live, sender, RETENTION.minusDays(1));
        long freshDeleted = message(deleted, sender, RETENTION.minusDays(1));
        List<?> broadcasts = jdbc.queryForList("SELECT * FROM broadcasts ORDER BY id");
        List<?> members = jdbc.queryForList("SELECT * FROM members ORDER BY id");

        assertThat(cleanup.cleanup().deleted()).isEqualTo(2);

        assertThat(messageIds()).containsExactly(freshLive, freshDeleted);
        assertThat(jdbc.queryForList("SELECT * FROM broadcasts ORDER BY id")).isEqualTo(broadcasts).isNotEmpty();
        assertThat(jdbc.queryForList("SELECT * FROM members ORDER BY id")).isEqualTo(members).isNotEmpty();
    }

    /**
     * 선행 검증을 통과한 요청이 행을 바꾸기 직전에 만료 삭제가 그 행을 지운다. 순서는 저장소를 감싼 대역으로 고정하고, 만료 삭제는 5분 빠른
     * 시계로 돌려 검증 때는 유효하던 메시지를 만료로 본다.
     */
    @Test
    void requestThatLosesToTheCleanupGets204WithoutNotice() throws Exception {
        long broadcast = f.liveBroadcast();
        long sender = f.member("ret02");
        String token = f.accessToken(sender);
        long message = message(broadcast, sender, RETENTION.minusMinutes(2));
        RawStompClient watcher = f.anonymousReady(broadcast);
        ChatRetentionCleanupService ahead = new ChatRetentionCleanupService(messages, retention, properties,
                transactions, Clock.offset(Clock.systemUTC(), Duration.ofMinutes(5)));
        List<Boolean> marked = new CopyOnWriteArrayList<>();
        doAnswer(call -> {
            CompletableFuture.runAsync(ahead::cleanup).get(10, TimeUnit.SECONDS);
            boolean changed = (boolean) call.callRealMethod();
            marked.add(changed);
            return changed;
        }).when(spiedMessages()).markDeleted(anyLong(), anyLong(), any());

        HttpResponse<String> response = delete(token, broadcast, message);

        assertThat(response.statusCode()).isEqualTo(204);
        assertThat(response.body()).isEmpty();
        assertThat(marked).containsExactly(false); // 실제로 물리 삭제에 졌다
        assertThat(messageIds()).isEmpty();
        assertNothing(watcher);
    }
}
