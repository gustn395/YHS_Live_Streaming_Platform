package com.yhs.livestreaming.comment;

import static com.yhs.livestreaming.comment.CommentHttpFixtures.await;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;

import com.jayway.jsonpath.JsonPath;
import com.yhs.livestreaming.broadcast.app.BroadcastService;
import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.comment.CommentHttpFixtures.Login;
import com.yhs.livestreaming.comment.CommentHttpFixtures.Response;
import com.yhs.livestreaming.global.security.jwt.AccessTokenIssuer;
import com.yhs.livestreaming.member.app.session.LoginSessionStore;
import java.net.http.HttpRequest;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import testsupport.AppIntegrationTest;

/**
 * CM-T024(CM-W06 몫)·CM-T023: 방송 삭제와 댓글 작성·목록·수정·삭제의 실제 트랜잭션 경쟁(CM-D010·CM-D016·CM-D019)과 이벤트에 기대지 않는
 * 차단·데이터 보존(CM-D006). 방송 상태 공개 계약({@link BroadcastQueryApi#findStatus})을 감싼 대역이 판정 직전 또는 직후에 요청을
 * 멈추고(CM-D026 (2)), 테스트는 도달을 확인한 뒤 실제 {@link BroadcastService#delete}로 삭제를 커밋하고 커밋 결과를 DB로 확인한 다음에만
 * 요청을 풀어 준다. 시간 지연에 기대지 않는다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AppIntegrationTest
class CommentBroadcastDeleteRaceIntegrationTest {

    private static final String BEFORE = "findStatus.before";
    private static final String AFTER = "findStatus.after";
    private static final String REQUEST = "request";

    private enum Operation {
        CREATE, LIST, EDIT, EDIT_SAME, DELETE // EDIT_SAME: 정규화하면 저장된 본문과 같은 수정(CM-D017 (3))
    }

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
    private BroadcastService broadcastService;
    @MockitoSpyBean
    private BroadcastQueryApi broadcasts;

    private final RaceGates gates = new RaceGates();
    private CommentHttpFixtures f;
    private long owner;
    private Login author;
    private long broadcast;
    private long comment;

    @BeforeEach
    void setUp() throws Exception {
        f = new CommentHttpFixtures(port, jdbc, issuer, sessions, redis);
        owner = f.member("owner01");
        author = f.login(f.member("author01"));
        broadcast = f.broadcast(owner, "READY");
        comment = f.comment(broadcast, author.memberId(), "처음");
        doAnswer(call -> {
            gates.reach(BEFORE);
            Object result = call.callRealMethod();
            gates.reach(AFTER);
            return result;
        }).when(broadcasts).findStatus(anyLong());
    }

    @AfterEach
    void cleanUp() {
        gates.releaseAll();
        reset(broadcasts);
        if (f != null) { // setUp이 픽스처를 만들기 전에 실패해도 정리 오류로 원인을 가리지 않는다
            f.awaitPending();
            f.cleanUp();
        }
    }

    private HttpRequest request(Operation operation, String gate) {
        return switch (operation) {
            case CREATE -> f.create(broadcast, author.accessToken(), author.memberId(), "새 댓글", gate);
            case LIST -> f.list(broadcast, gate);
            case EDIT -> f.edit(broadcast, comment, author.accessToken(), "수정", gate);
            case EDIT_SAME -> f.edit(broadcast, comment, author.accessToken(), " 처음 ", gate);
            case DELETE -> f.delete(broadcast, comment, author.accessToken(), gate);
        };
    }

    /** 요청을 {@code point}에서 멈춘 채 방송 삭제를 커밋하고, 커밋을 확인한 뒤 요청을 풀어 응답을 돌려준다. */
    private Response deleteBroadcastWhilePaused(Operation operation, String point) throws Exception {
        gates.open(REQUEST, point);
        CompletableFuture<Response> pending = f.sendAsync(request(operation, REQUEST));
        gates.awaitArrived(REQUEST);

        // 자기 트랜잭션으로 커밋한다. 제한 시간을 넘기면 멈춘 요청부터 풀어 그 요청이 쥔 자원을 놓게 한다
        CommentHttpFixtures.commitWithin(() -> broadcastService.delete(broadcast, owner), gates::releaseAll);
        assertThat(f.broadcastDeleted(broadcast)).isTrue();
        assertThat(pending).isNotDone();

        gates.release(REQUEST);
        return await(pending);
    }

    @ParameterizedTest
    @EnumSource(Operation.class)
    void deletionCommittedBeforeTheBroadcastCheckRejectsTheRequestWithoutChanges(Operation operation) throws Exception {
        Map<String, Object> before = f.row(comment);

        Response response = deleteBroadcastWhilePaused(operation, BEFORE);

        assertThat(response.status()).isEqualTo(404);
        assertThat(response.code()).isEqualTo("BROADCAST_NOT_FOUND");
        assertThat(f.commentCount()).isOne();
        assertThat(f.row(comment)).isEqualTo(before);
    }

    @ParameterizedTest
    @EnumSource(Operation.class)
    void deletionCommittedAfterTheBroadcastCheckLetsTheRequestSucceed(Operation operation) throws Exception {
        Map<String, Object> before = f.row(comment);

        Response response = deleteBroadcastWhilePaused(operation, AFTER);

        switch (operation) {
            case CREATE -> {
                assertThat(response.status()).isEqualTo(201);
                long created = ((Number) JsonPath.read(response.body(), "$.id")).longValue();
                assertThat(f.row(created)).containsEntry("broadcast_id", broadcast).containsEntry("content", "새 댓글");
                assertThat(f.row(comment)).isEqualTo(before);
            }
            case LIST -> {
                assertThat(response.status()).isEqualTo(200);
                List<Number> ids = JsonPath.read(response.body(), "$.items[*].id");
                assertThat(ids).extracting(Number::longValue).containsExactly(comment);
            }
            case EDIT -> {
                assertThat(response.status()).isEqualTo(200);
                assertThat(f.row(comment)).containsEntry("content", "수정").containsEntry("version", 1L);
            }
            case EDIT_SAME -> {
                assertThat(response.status()).isEqualTo(200);
                assertThat(f.row(comment)).isEqualTo(before); // 선행 판정을 모두 통과했고 UPDATE가 없다
            }
            case DELETE -> {
                assertThat(response.status()).isEqualTo(204);
                assertThat(f.row(comment).get("deleted_at")).isNotNull();
                assertThat(f.row(comment)).containsEntry("version", 1L);
            }
        }
        // 삭제 커밋 뒤의 새 요청은 공개 조회·작성 모두 막힌다
        Response list = f.send(f.list(broadcast, null));
        assertThat(list.status()).isEqualTo(404);
        assertThat(list.code()).isEqualTo("BROADCAST_NOT_FOUND");
        Response create = f.send(f.create(broadcast, author.accessToken(), author.memberId(), "늦은 댓글", null));
        assertThat(create.status()).isEqualTo(404);
        assertThat(create.code()).isEqualTo("BROADCAST_NOT_FOUND");
    }

    @Test
    void deletionBlocksNewRequestsRightAfterCommitAndKeepsCommentRows() throws Exception { // CM-T023
        long removed = f.comment(broadcast, author.memberId(), "지운 댓글");
        assertThat(f.send(f.delete(broadcast, removed, author.accessToken(), null)).status()).isEqualTo(204);
        Map<String, Object> visible = f.row(comment);
        Map<String, Object> deleted = f.row(removed);

        broadcastService.delete(broadcast, owner);

        // 이벤트 소비자 없이 상태를 직접 확인하므로 커밋 직후의 첫 요청부터 막힌다
        for (Response response : List.of(f.send(f.list(broadcast, null)),
                f.send(f.create(broadcast, author.accessToken(), author.memberId(), "새 댓글", null)))) {
            assertThat(response.status()).isEqualTo(404);
            assertThat(response.code()).isEqualTo("BROADCAST_NOT_FOUND");
        }
        // 방송 삭제는 댓글 행·삭제 시각·version을 바꾸지 않는다
        assertThat(f.row(comment)).isEqualTo(visible);
        assertThat(f.row(removed)).isEqualTo(deleted);
        assertThat(visible.get("deleted_at")).isNull();
        assertThat(f.commentCount()).isEqualTo(2);
    }
}
