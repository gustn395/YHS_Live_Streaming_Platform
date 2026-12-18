package com.yhs.livestreaming.comment;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.yhs.livestreaming.comment.CommentHttpFixtures.Login;
import com.yhs.livestreaming.comment.CommentHttpFixtures.Response;
import com.yhs.livestreaming.global.security.jwt.AccessTokenIssuer;
import com.yhs.livestreaming.member.app.session.LoginSessionStore;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import testsupport.AppIntegrationTest;
import testsupport.RealCsrf;

/**
 * CM-T026(CM-W06 몫)·CM-T011(CM-W06 몫): 인증 객체를 주입하지 않고, 실제 발급기·로그인 세션 저장소로 만든 Access 쿠키와 실제 CSRF 발급
 * API의 토큰으로 실제 포트에 작성·수정·삭제한다(CM-D026 (4)). 공통 보안 필터(JWT·로그인 세션 확인)·CSRF 이중 제출·{@code @CurrentMember}를
 * 모두 거친다. 삭제 API로 지운 댓글이 공개 목록과 전체 수에서 빠지는지도 같은 경로로 확인한다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AppIntegrationTest
class CommentRealCookieApiIntegrationTest {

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

    private CommentHttpFixtures f;
    private Login author;
    private long broadcast;

    @BeforeEach
    void setUp() throws Exception {
        f = new CommentHttpFixtures(port, jdbc, issuer, sessions, redis);
        author = f.login(f.member("author01"));
        broadcast = f.broadcast(f.member("owner01"), "LIVE");
    }

    @AfterEach
    void cleanUp() {
        if (f != null) { // setUp이 픽스처를 만들기 전에 실패해도 정리 오류로 원인을 가리지 않는다
            f.awaitPending();
            f.cleanUp();
        }
    }

    @Test
    void createEditAndDeleteSucceedWithTheRealAccessCookieAndCsrfToken() throws Exception {
        Response created = f.send(f.create(broadcast, author.accessToken(), author.memberId(), "실제 쿠키", null));
        assertThat(created.status()).isEqualTo(201);
        long comment = ((Number) JsonPath.read(created.body(), "$.id")).longValue();
        assertThat(((Number) JsonPath.read(created.body(), "$.authorId")).longValue()).isEqualTo(author.memberId());
        assertThat(f.row(comment)).containsEntry("author_id", author.memberId()).containsEntry("content", "실제 쿠키");

        Response edited = f.send(f.edit(broadcast, comment, author.accessToken(), "고친 본문", null));
        assertThat(edited.status()).isEqualTo(200);
        assertThat(f.row(comment)).containsEntry("content", "고친 본문").containsEntry("version", 1L);

        Response deleted = f.send(f.delete(broadcast, comment, author.accessToken(), null));
        assertThat(deleted.status()).isEqualTo(204);
        assertThat(f.row(comment).get("deleted_at")).isNotNull();
    }

    @Test
    void theRealCookieWithoutTheCsrfHeaderIsRejectedForEveryChange() throws Exception {
        long comment = f.comment(broadcast, author.memberId(), "처음");
        Map<String, Object> before = f.row(comment);
        List<HttpRequest> changes = List.of(
                f.create(broadcast, author.accessToken(), author.memberId(), "새 댓글", null),
                f.edit(broadcast, comment, author.accessToken(), "수정", null),
                f.delete(broadcast, comment, author.accessToken(), null));

        for (HttpRequest change : changes) {
            HttpRequest withoutHeader = HttpRequest.newBuilder(change, (name, value) -> !RealCsrf.HEADER.equals(name))
                    .build();
            Response response = f.send(withoutHeader);
            assertThat(response.status()).isEqualTo(403);
            assertThat(response.code()).isEqualTo("AUTH_CSRF_INVALID");
        }
        assertThat(f.commentCount()).isOne();
        assertThat(f.row(comment)).isEqualTo(before);
    }

    @Test
    void commentsDeletedThroughTheApiLeaveThePublicListAndItsTotals() throws Exception { // CM-T011
        long oldest = f.comment(broadcast, author.memberId(), "첫째", Duration.ofHours(3));
        long removed = f.comment(broadcast, author.memberId(), "둘째", Duration.ofHours(2));
        long newest = f.comment(broadcast, author.memberId(), "셋째", Duration.ofHours(1));

        assertThat(f.send(f.delete(broadcast, removed, author.accessToken(), null)).status()).isEqualTo(204);

        Response all = f.send(f.list(broadcast, null));
        assertThat(all.status()).isEqualTo(200);
        List<Number> ids = JsonPath.read(all.body(), "$.items[*].id");
        assertThat(ids).extracting(Number::longValue).containsExactly(newest, oldest);
        assertThat(((Number) JsonPath.read(all.body(), "$.totalElements")).longValue()).isEqualTo(2);
        assertThat((Integer) JsonPath.read(all.body(), "$.totalPages")).isOne();

        Response paged = f.send(f.request("GET", "/api/v1/broadcasts/" + broadcast + "/comments?page=1&size=1", null,
                null, null));
        assertThat(paged.status()).isEqualTo(200);
        List<Number> second = JsonPath.read(paged.body(), "$.items[*].id");
        assertThat(second).extracting(Number::longValue).containsExactly(oldest);
        assertThat((Integer) JsonPath.read(paged.body(), "$.totalPages")).isEqualTo(2);
    }
}
