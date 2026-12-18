package com.yhs.livestreaming.comment;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.yhs.livestreaming.chat.app.ChatRetentionCleanupService;
import com.yhs.livestreaming.comment.CommentHttpFixtures.Response;
import com.yhs.livestreaming.global.security.jwt.AccessTokenIssuer;
import com.yhs.livestreaming.member.app.session.LoginSessionStore;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import testsupport.AppIntegrationTest;

/**
 * CM-T028: 댓글에는 자동 만료가 없고 Chat의 30일 만료 삭제가 댓글을 지우지 않는다(원문 CM-07, CM-D003). 31일 전 채팅을 대조군으로 두어
 * 만료 삭제가 실제로 돌았음을 확인하고, 같은 나이의 댓글(논리 삭제된 것 포함)은 행이 그대로이며 공개 목록에 나오는지 본다(CM-D026 (5)).
 * 자동 실행은 테스트 프로필에서 꺼져 있어 서비스를 직접 부른다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AppIntegrationTest
class CommentRetentionIntegrationTest {

    private static final Duration EXPIRED = Duration.ofDays(31);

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
    private ChatRetentionCleanupService chatCleanup;

    private CommentHttpFixtures f;

    @BeforeEach
    void setUp() throws Exception {
        f = new CommentHttpFixtures(port, jdbc, issuer, sessions, redis);
    }

    @AfterEach
    void cleanUp() {
        if (f != null) { // setUp이 픽스처를 만들기 전에 실패해도 정리 오류로 원인을 가리지 않는다
            f.cleanUp();
        }
    }

    private long chatMessage(long broadcastId, long senderId, Duration age) {
        return jdbc.queryForObject("INSERT INTO chat_messages (broadcast_id, sender_id, client_message_id, message_type, "
                + "content, created_at) VALUES (?, ?, ?, 'TEXT', '채팅', ?) RETURNING id", Long.class, broadcastId,
                senderId, UUID.randomUUID(), Timestamp.from(Instant.now().minus(age)));
    }

    private List<Long> chatIds() {
        return jdbc.queryForList("SELECT id FROM chat_messages ORDER BY id", Long.class);
    }

    @Test
    void chatExpiryDeletesOldChatButKeepsCommentsOfTheSameAge() throws Exception {
        long author = f.member("author01");
        long broadcast = f.broadcast(f.member("owner01"), "ENDED");
        long expiredChat = chatMessage(broadcast, author, EXPIRED);
        long recentChat = chatMessage(broadcast, author, Duration.ofDays(1));
        long oldComment = f.comment(broadcast, author, "오래된 댓글", EXPIRED);
        long oldDeleted = f.comment(broadcast, author, "지운 오래된 댓글", EXPIRED.plusHours(1));
        jdbc.update("UPDATE comments SET deleted_at = now() - interval '31 days' WHERE id = ?", oldDeleted);
        Map<String, Object> commentBefore = f.row(oldComment);
        Map<String, Object> deletedBefore = f.row(oldDeleted);

        chatCleanup.cleanup();

        assertThat(chatIds()).containsExactly(recentChat).doesNotContain(expiredChat); // 대조군: 만료 삭제가 돌았다
        assertThat(f.row(oldComment)).isEqualTo(commentBefore);
        assertThat(f.row(oldDeleted)).isEqualTo(deletedBefore);
        Response list = f.send(f.list(broadcast, null));
        assertThat(list.status()).isEqualTo(200);
        List<Number> ids = JsonPath.read(list.body(), "$.items[*].id");
        assertThat(ids).extracting(Number::longValue).containsExactly(oldComment);
    }
}
