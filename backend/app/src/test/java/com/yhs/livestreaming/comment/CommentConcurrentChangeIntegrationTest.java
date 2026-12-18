package com.yhs.livestreaming.comment;

import static com.yhs.livestreaming.comment.CommentHttpFixtures.await;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;

import com.jayway.jsonpath.JsonPath;
import com.yhs.livestreaming.comment.CommentHttpFixtures.Login;
import com.yhs.livestreaming.comment.CommentHttpFixtures.Response;
import com.yhs.livestreaming.comment.app.CommentRepository;
import com.yhs.livestreaming.global.security.jwt.AccessTokenIssuer;
import com.yhs.livestreaming.member.app.session.LoginSessionStore;
import java.net.http.HttpRequest;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import testsupport.AppIntegrationTest;

/**
 * CM-T025·CM-T017(CM-W06 몫): 같은 댓글의 수정·수정, 수정·삭제, 삭제·삭제 경쟁(CM-D017·CM-D018, 실제 PostgreSQL). 두 요청을 Comment
 * 저장소 포트의 댓글 조회 직후에 멈춰 같은 version을 읽게 하고(CM-D026 (3)), 먼저 풀어 준 요청의 성공 응답(커밋 뒤에만 나간다)과 DB의
 * version 증가로 커밋을 확인한 다음에만 나머지를 푼다. 승자·패자의 응답과 최종 본문·삭제 시각·version을 본다.
 *
 * <p>같은 본문 수정은 UPDATE가 없어 충돌을 감지하지 않는다(CM-D017 (3)·(6)). 그 200은 선행 판정(CM-D018 (1))을 모두 통과하고 정규화한
 * 본문이 같을 때뿐이다: 이미 삭제가 커밋된 뒤에 들어온 같은 본문 수정은 선행 판정에서 404다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AppIntegrationTest
class CommentConcurrentChangeIntegrationTest {

    private static final String READ = "findById.after";
    private static final String ORIGINAL = "처음";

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
    @MockitoSpyBean
    private CommentRepository comments;

    private final RaceGates gates = new RaceGates();
    private CommentHttpFixtures f;
    private Login author;
    private long broadcast;
    private long comment;

    @BeforeEach
    void setUp() throws Exception {
        f = new CommentHttpFixtures(port, jdbc, issuer, sessions, redis);
        author = f.login(f.member("author01"));
        broadcast = f.broadcast(f.member("owner01"), "ENDED");
        comment = f.comment(broadcast, author.memberId(), ORIGINAL);
        doAnswer(call -> {
            Object result = call.callRealMethod();
            gates.reach(READ);
            return result;
        }).when(comments).findById(anyLong());
    }

    @AfterEach
    void cleanUp() {
        gates.releaseAll();
        reset(comments);
        if (f != null) { // setUp이 픽스처를 만들기 전에 실패해도 정리 오류로 원인을 가리지 않는다
            f.awaitPending();
            f.cleanUp();
        }
    }

    private HttpRequest edit(String content, String gate) {
        return f.edit(broadcast, comment, author.accessToken(), content, gate);
    }

    private HttpRequest delete(String gate) {
        return f.delete(broadcast, comment, author.accessToken(), gate);
    }

    /** 요청을 보내고 댓글을 읽은 직후 지점에 실제로 도달할 때까지 기다린다. */
    private CompletableFuture<Response> readAndPause(String name, HttpRequest request) {
        gates.open(name, READ);
        CompletableFuture<Response> pending = f.sendAsync(request);
        gates.awaitArrived(name);
        return pending;
    }

    private Response finish(String name, CompletableFuture<Response> pending) throws Exception {
        gates.release(name);
        return await(pending);
    }

    private long version() {
        return (Long) f.row(comment).get("version");
    }

    private static void assertConflict(Response response) {
        assertThat(response.status()).isEqualTo(409);
        assertThat(response.code()).isEqualTo("COMMENT_CHANGE_CONFLICT");
    }

    @Test
    void editEditKeepsOnlyTheFirstCommit() throws Exception {
        CompletableFuture<Response> first = readAndPause("first", edit("먼저 수정", "first"));
        CompletableFuture<Response> second = readAndPause("second", edit("나중 수정", "second"));
        assertThat(version()).isZero(); // 둘 다 version 0을 읽었다

        // 패자 응답을 version보다 먼저 본다: 낙관적 잠금이 빠지면 version 단언보다 패자의 200 덮어쓰기에서 먼저 실패한다
        Response winner = finish("first", first);
        assertThat(winner.status()).isEqualTo(200);
        assertThat(f.row(comment)).containsEntry("content", "먼저 수정");

        assertConflict(finish("second", second));
        assertThat(f.row(comment)).containsEntry("content", "먼저 수정").containsEntry("version", 1L);
        assertThat(f.row(comment).get("deleted_at")).isNull();
    }

    @Test
    void editWinsAndTheOverlappingDeleteConflicts() throws Exception {
        CompletableFuture<Response> editing = readAndPause("edit", edit("수정", "edit"));
        CompletableFuture<Response> deleting = readAndPause("delete", delete("delete"));

        assertThat(finish("edit", editing).status()).isEqualTo(200);

        assertConflict(finish("delete", deleting)); // 삭제는 커밋 때 UPDATE한다
        assertThat(f.row(comment)).containsEntry("content", "수정").containsEntry("version", 1L);
        assertThat(f.row(comment).get("deleted_at")).isNull();
    }

    @Test
    void deleteWinsAndTheDeletedCommentIsNotEdited() throws Exception {
        CompletableFuture<Response> deleting = readAndPause("delete", delete("delete"));
        CompletableFuture<Response> editing = readAndPause("edit", edit("수정", "edit"));

        assertThat(finish("delete", deleting).status()).isEqualTo(204);
        assertThat(f.row(comment).get("deleted_at")).isNotNull();

        assertConflict(finish("edit", editing)); // 수정은 flush 때 UPDATE한다
        assertThat(f.row(comment)).containsEntry("content", ORIGINAL).containsEntry("version", 1L);
        assertThat(f.row(comment).get("deleted_at")).isNotNull();
    }

    @Test
    void deleteDeleteConflictsOnceAndTheRetryIsNoContent() throws Exception {
        CompletableFuture<Response> first = readAndPause("first", delete("first"));
        CompletableFuture<Response> second = readAndPause("second", delete("second"));

        assertThat(finish("first", first).status()).isEqualTo(204);
        Map<String, Object> deleted = f.row(comment);
        assertThat(deleted.get("deleted_at")).isNotNull();

        assertConflict(finish("second", second)); // 상대도 삭제였지만 진 삭제는 409(CM-D018 (6))
        assertThat(f.row(comment)).isEqualTo(deleted);
        assertThat(deleted).containsEntry("version", 1L);

        Response retry = f.send(delete(null)); // 선행 판정을 모두 통과하고 이미 삭제됐으므로 UPDATE 없이 204
        assertThat(retry.status()).isEqualTo(204);
        assertThat(f.row(comment)).isEqualTo(deleted);
    }

    @Test
    void sameContentEditDoesNotDetectOrUndoARealEditCommittedFirst() throws Exception {
        CompletableFuture<Response> same = readAndPause("same", edit("  " + ORIGINAL + " ", "same"));
        CompletableFuture<Response> real = readAndPause("real", edit("수정", "real"));

        assertThat(finish("real", real).status()).isEqualTo(200);
        Map<String, Object> edited = f.row(comment);
        assertThat(edited).containsEntry("content", "수정").containsEntry("version", 1L);

        Response response = finish("same", same); // 정규화한 본문이 읽은 값과 같아 UPDATE가 없다
        assertThat(response.status()).isEqualTo(200);
        assertThat((String) JsonPath.read(response.body(), "$.content")).isEqualTo(ORIGINAL);
        assertThat(f.row(comment)).isEqualTo(edited);
    }

    @Test
    void sameContentEditCommittedFirstLeavesTheRealEditToSucceed() throws Exception {
        CompletableFuture<Response> same = readAndPause("same", edit(ORIGINAL, "same"));
        CompletableFuture<Response> real = readAndPause("real", edit("수정", "real"));
        Map<String, Object> before = f.row(comment);

        assertThat(finish("same", same).status()).isEqualTo(200);
        assertThat(f.row(comment)).isEqualTo(before); // UPDATE 없음: version을 올리지 않는다

        assertThat(finish("real", real).status()).isEqualTo(200);
        assertThat(f.row(comment)).containsEntry("content", "수정").containsEntry("version", 1L);
    }

    @Test
    void sameContentEditOverlappingADeleteIsOkButDoesNotTouchTheDeletedRow() throws Exception {
        CompletableFuture<Response> same = readAndPause("same", edit(ORIGINAL, "same"));
        CompletableFuture<Response> deleting = readAndPause("delete", delete("delete"));

        assertThat(finish("delete", deleting).status()).isEqualTo(204);
        Map<String, Object> deleted = f.row(comment);

        // 읽을 때는 삭제 전이라 선행 판정을 모두 통과했다. 알려진 한계(CM-D017 (6))대로 200이고 삭제된 행은 그대로다
        assertThat(finish("same", same).status()).isEqualTo(200);
        assertThat(f.row(comment)).isEqualTo(deleted);
    }

    @Test
    void sameContentEditFromAnotherMemberFailsTheAuthorCheck() throws Exception {
        Login other = f.login(f.member("other01"));
        Map<String, Object> before = f.row(comment);

        // 본문이 같아도 작성자 판정이 먼저다: 200으로 끝나지 않는다(CM-D026 (3))
        Response response = f.send(f.edit(broadcast, comment, other.accessToken(), ORIGINAL, null));

        assertThat(response.status()).isEqualTo(403);
        assertThat(response.code()).isEqualTo("AUTH_ACCESS_DENIED");
        assertThat(f.row(comment)).isEqualTo(before);
    }

    @Test
    void sameContentEditArrivingAfterTheDeleteCommitFailsThePrecedingChecks() throws Exception {
        assertThat(f.send(delete(null)).status()).isEqualTo(204);
        Map<String, Object> deleted = f.row(comment);

        Response response = f.send(edit(ORIGINAL, null)); // 삭제 여부 판정에서 막힌다(CM-D018 (4))

        assertThat(response.status()).isEqualTo(404);
        assertThat(response.code()).isEqualTo("COMMENT_NOT_FOUND");
        assertThat(f.row(comment)).isEqualTo(deleted);
    }
}
