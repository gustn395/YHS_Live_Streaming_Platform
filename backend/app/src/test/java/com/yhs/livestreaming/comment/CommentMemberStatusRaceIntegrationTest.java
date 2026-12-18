package com.yhs.livestreaming.comment;

import static com.yhs.livestreaming.comment.CommentHttpFixtures.await;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;

import com.yhs.livestreaming.comment.CommentHttpFixtures.Login;
import com.yhs.livestreaming.comment.CommentHttpFixtures.Response;
import com.yhs.livestreaming.global.security.jwt.AccessTokenIssuer;
import com.yhs.livestreaming.member.app.admin.AdminMemberChangeService;
import com.yhs.livestreaming.member.app.api.MemberQueryApi;
import com.yhs.livestreaming.member.app.password.PasswordHasher;
import com.yhs.livestreaming.member.app.session.LoginSessionStore;
import com.yhs.livestreaming.member.app.withdrawal.WithdrawalService;
import com.yhs.livestreaming.member.domain.AccountStatus;
import java.net.http.HttpRequest;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import testsupport.AppIntegrationTest;

/**
 * CM-T035·CM-T036(CM-W06 몫): 회원 탈퇴·정지와 댓글 작성·수정·삭제의 실제 트랜잭션 경쟁(CM-D011·CM-D020). 거부를 둘로 나눈다(CM-D026 (2)):
 * 상태 변경이 커밋되며 로그인 세션도 폐기되므로 그 뒤에 들어온 요청은 인증 단계에서 401이고, 이미 인증을 통과한 요청은 서비스의 회원 상태
 * 확인({@link MemberQueryApi#findById}) 전에 커밋되면 403, 확인 뒤에 커밋되면 성공한다. 멈춤은 그 공개 계약을 감싼 대역에 두고, 상대 쪽은 실제
 * {@link WithdrawalService}·{@link AdminMemberChangeService}로 커밋한 뒤 DB로 커밋을 확인하고 나서 요청을 푼다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AppIntegrationTest
class CommentMemberStatusRaceIntegrationTest {

    private static final String PASSWORD = "correct horse battery staple";
    private static final String BEFORE = "member.before";
    private static final String AFTER = "member.after";
    private static final String REQUEST = "request";

    private enum Change {
        WITHDRAW, SUSPEND
    }

    private enum Operation {
        CREATE, EDIT, EDIT_SAME, DELETE // EDIT_SAME: 정규화하면 저장된 본문과 같은 수정(CM-D017 (3))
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
    private PasswordHasher hasher;
    @Autowired
    private WithdrawalService withdrawals;
    @Autowired
    private AdminMemberChangeService adminChanges;
    @MockitoSpyBean
    private MemberQueryApi members;

    private final RaceGates gates = new RaceGates();
    private CommentHttpFixtures f;
    private long admin;
    private Login author;
    private long broadcast;
    private long comment;

    @BeforeEach
    void setUp() throws Exception {
        f = new CommentHttpFixtures(port, jdbc, issuer, sessions, redis);
        admin = f.member("admin001", "ADMIN", "x");
        author = f.login(f.member("author01", "USER", hasher.hash(PASSWORD)));
        broadcast = f.broadcast(f.member("owner01"), "LIVE");
        comment = f.comment(broadcast, author.memberId(), "처음");
        doAnswer(call -> {
            gates.reach(BEFORE);
            Object result = call.callRealMethod();
            gates.reach(AFTER);
            return result;
        }).when(members).findById(anyLong());
    }

    @AfterEach
    void cleanUp() {
        gates.releaseAll();
        reset(members);
        if (f != null) { // setUp이 픽스처를 만들기 전에 실패해도 정리 오류로 원인을 가리지 않는다
            f.awaitPending();
            f.cleanUp();
        }
    }

    private HttpRequest request(Operation operation, String gate) {
        return switch (operation) {
            case CREATE -> f.create(broadcast, author.accessToken(), author.memberId(), "새 댓글", gate);
            case EDIT -> f.edit(broadcast, comment, author.accessToken(), "수정", gate);
            case EDIT_SAME -> f.edit(broadcast, comment, author.accessToken(), " 처음 ", gate);
            case DELETE -> f.delete(broadcast, comment, author.accessToken(), gate);
        };
    }

    /** 실제 서비스로 상태 변경을 커밋하고 DB로 확인한다. 두 서비스 모두 커밋 전에 로그인 세션을 폐기한다(MB-D038·MB-D045). */
    private void commit(Change change) {
        switch (change) {
            case WITHDRAW -> {
                withdrawals.withdraw(author.me(), author.memberId(), PASSWORD, null);
                assertThat(f.accountStatus(author.memberId())).isEqualTo(AccountStatus.WITHDRAWN.name());
            }
            case SUSPEND -> {
                adminChanges.changeStatus(admin, author.memberId(), AccountStatus.DISABLED, "CM-T036 경쟁 검증");
                assertThat(f.accountStatus(author.memberId())).isEqualTo(AccountStatus.DISABLED.name());
            }
        }
    }

    private Response commitWhilePaused(Change change, Operation operation, String point) throws Exception {
        gates.open(REQUEST, point);
        CompletableFuture<Response> pending = f.sendAsync(request(operation, REQUEST));
        gates.awaitArrived(REQUEST); // 인증을 통과해 서비스의 회원 확인 지점에 와 있다

        CommentHttpFixtures.commitWithin(() -> commit(change), gates::releaseAll); // 초과 때 멈춘 요청부터 푼다
        assertThat(pending).isNotDone();

        gates.release(REQUEST);
        return await(pending);
    }

    private void assertUnchanged(Map<String, Object> before) {
        assertThat(f.commentCount()).isOne();
        assertThat(f.row(comment)).isEqualTo(before);
    }

    @ParameterizedTest
    @CsvSource({"WITHDRAW,CREATE", "WITHDRAW,EDIT", "WITHDRAW,EDIT_SAME", "WITHDRAW,DELETE", "SUSPEND,CREATE",
            "SUSPEND,EDIT", "SUSPEND,EDIT_SAME", "SUSPEND,DELETE"})
    void requestArrivingAfterTheCommitIsRejectedAtAuthentication(Change change, Operation operation) throws Exception {
        Map<String, Object> before = f.row(comment);
        commit(change);

        Response response = f.send(request(operation, null));

        assertThat(response.status()).isEqualTo(401);
        assertThat(response.code()).isEqualTo("AUTH_UNAUTHENTICATED");
        assertUnchanged(before);
    }

    @ParameterizedTest
    @CsvSource({"WITHDRAW,CREATE", "WITHDRAW,EDIT", "WITHDRAW,EDIT_SAME", "WITHDRAW,DELETE", "SUSPEND,CREATE",
            "SUSPEND,EDIT", "SUSPEND,EDIT_SAME", "SUSPEND,DELETE"})
    void commitBeforeTheMemberCheckIsRejectedByTheService(Change change, Operation operation) throws Exception {
        Map<String, Object> before = f.row(comment);

        Response response = commitWhilePaused(change, operation, BEFORE);

        assertThat(response.status()).isEqualTo(403);
        assertThat(response.code()).isEqualTo("AUTH_ACCESS_DENIED");
        assertUnchanged(before);
    }

    @ParameterizedTest
    @CsvSource({"WITHDRAW,CREATE", "WITHDRAW,EDIT", "WITHDRAW,EDIT_SAME", "WITHDRAW,DELETE", "SUSPEND,CREATE",
            "SUSPEND,EDIT", "SUSPEND,EDIT_SAME", "SUSPEND,DELETE"})
    void commitAfterTheMemberCheckLetsTheRequestSucceed(Change change, Operation operation) throws Exception {
        Response response = commitWhilePaused(change, operation, AFTER);

        switch (operation) {
            case CREATE -> {
                assertThat(response.status()).isEqualTo(201);
                assertThat(f.commentCount()).isEqualTo(2);
                assertThat(jdbc.queryForMap("SELECT author_id, content FROM comments WHERE id <> ?", comment))
                        .containsEntry("author_id", author.memberId()).containsEntry("content", "새 댓글");
            }
            case EDIT -> {
                assertThat(response.status()).isEqualTo(200);
                assertThat(f.row(comment)).containsEntry("content", "수정").containsEntry("version", 1L);
            }
            case EDIT_SAME -> {
                assertThat(response.status()).isEqualTo(200);
                assertThat(f.row(comment)).containsEntry("content", "처음").containsEntry("version", 0L);
            }
            case DELETE -> {
                assertThat(response.status()).isEqualTo(204);
                assertThat(f.row(comment).get("deleted_at")).isNotNull();
                assertThat(f.row(comment)).containsEntry("version", 1L);
            }
        }
    }
}
