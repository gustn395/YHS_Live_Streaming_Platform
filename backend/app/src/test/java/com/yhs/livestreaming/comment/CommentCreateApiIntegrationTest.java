package com.yhs.livestreaming.comment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static testsupport.TestAuthentications.member;

import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import testsupport.AppIntegrationTest;
import testsupport.RealCsrf;

/**
 * CM-T003~T008·T026·T027·T034: 댓글 작성 REST(CM-D010~D013). 실제 보안 체인과 PostgreSQL을 쓴다. 테스트 메서드에 트랜잭션이 없으므로
 * 서비스 트랜잭션은 요청이 끝날 때 실제로 커밋·롤백된다. 장애는 대역이 아니라 DB에서 일으킨다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@AppIntegrationTest
class CommentCreateApiIntegrationTest {

    private static final String INTERNAL_MESSAGE = "internal-db-detail";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private String csrf;
    private long author;
    private long broadcast;
    private int sequence;

    @BeforeEach
    void setUp() throws Exception {
        csrf = RealCsrf.issue(mockMvc);
        author = insertMember("viewer01", "시청자", "ACTIVE");
        broadcast = insertBroadcast("READY", false);
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM comments");
        jdbc.update("DELETE FROM broadcasts");
        jdbc.update("DELETE FROM members");
    }

    private long insertMember(String username, String nickname, String status) {
        return jdbc.queryForObject("INSERT INTO members (username, password_hash, email, email_verified, nickname, role, "
                + "account_type, account_status, created_at, updated_at) VALUES (?, 'x', ?, true, ?, 'USER', 'LOCAL', "
                + "?, now(), now()) RETURNING id", Long.class, username, username + "@example.com", nickname, status);
    }

    /** 도메인을 거치지 않는 상태별 방송 Fixture(BC-D014). */
    private long insertBroadcast(String status, boolean deleted) {
        return jdbc.queryForObject("""
                INSERT INTO broadcasts (owner_id, title, stream_path_id, status, active_stream_session_id, started_at,
                    interrupted_at, reconnect_deadline_at, ended_at, deleted_at, version, created_at, updated_at)
                SELECT 999999, '방송', ?, s, CASE WHEN s = 'READY' THEN NULL ELSE gen_random_uuid() END,
                       CASE WHEN s = 'READY' THEN NULL ELSE t END,
                       CASE WHEN s = 'INTERRUPTED' THEN t + interval '1 second' END,
                       CASE WHEN s = 'INTERRUPTED' THEN now() + interval '1 hour' END,
                       CASE WHEN s = 'ENDED' THEN t + interval '1 second' END,
                       CASE WHEN ? THEN now() END, 0, now(), now()
                FROM (SELECT ?::varchar AS s, now() - interval '1 hour' AS t) x
                RETURNING id
                """, Long.class, String.format("%032d", ++sequence), deleted, status);
    }

    private int commentCount() {
        return jdbc.queryForObject("SELECT count(*) FROM comments", Integer.class);
    }

    private static String json(String content) {
        return "{\"content\":\"" + content + "\"}";
    }

    private MockHttpServletRequestBuilder request(Object broadcastId, String body) {
        return post("/api/v1/broadcasts/" + broadcastId + "/comments").contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private ResultActions create(Object broadcastId, String body) throws Exception {
        return mockMvc.perform(request(broadcastId, body).with(member(author)).with(RealCsrf.token(csrf)));
    }

    private void assertProblem(ResultActions result, int status, String code) throws Exception {
        result.andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value(code));
        assertThat(commentCount()).isZero();
    }

    @Test
    void returnsTheStoredCommentWithoutLocation() throws Exception { // CM-T003
        String body = create(broadcast, json("  첫 줄\\r\\n둘째 줄 "))
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist("Location"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        Map<String, Object> json = JsonPath.parse(body).read("$");
        assertThat(json).containsOnlyKeys("id", "broadcastId", "authorId", "authorNickname", "content", "createdAt",
                "updatedAt");
        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM comments");
        assertThat(((Number) json.get("id")).longValue()).isEqualTo(row.get("id"));
        assertThat(((Number) json.get("broadcastId")).longValue()).isEqualTo(broadcast).isEqualTo(row.get("broadcast_id"));
        assertThat(((Number) json.get("authorId")).longValue()).isEqualTo(author).isEqualTo(row.get("author_id"));
        assertThat(json.get("authorNickname")).isEqualTo("시청자");
        assertThat(json.get("content")).isEqualTo("첫 줄\n둘째 줄").isEqualTo(row.get("content"));
        assertThat(Instant.parse((String) json.get("createdAt"))).isEqualTo(stored("created_at"));
        assertThat(Instant.parse((String) json.get("updatedAt"))).isEqualTo(stored("updated_at"));
    }

    private Instant stored(String column) {
        return jdbc.queryForObject("SELECT " + column + " FROM comments", OffsetDateTime.class).toInstant();
    }

    @ParameterizedTest
    @ValueSource(strings = {"READY", "LIVE", "INTERRUPTED", "ENDED"})
    void everyBroadcastStatusAcceptsComments(String broadcastStatus) throws Exception { // CM-T007
        create(insertBroadcast(broadcastStatus, false), json("본문")).andExpect(status().isCreated());

        assertThat(commentCount()).isOne();
    }

    @Test
    void anonymousWithCsrfIsUnauthenticated() throws Exception { // CM-T004
        assertProblem(mockMvc.perform(request(broadcast, json("본문")).with(RealCsrf.token(csrf))), 401,
                "AUTH_UNAUTHENTICATED");
    }

    @Test
    void missingCsrfIsForbiddenWhetherOrNotLoggedIn() throws Exception { // CM-T004, CM-T026
        assertProblem(mockMvc.perform(request(broadcast, json("본문"))), 403, "AUTH_CSRF_INVALID");
        assertProblem(mockMvc.perform(request(broadcast, json("본문")).with(member(author))), 403, "AUTH_CSRF_INVALID");
    }

    @Test
    void authorInTheBodyIsIgnored() throws Exception { // CM-T005
        long victim = insertMember("victim01", "다른 회원", "ACTIVE");

        create(broadcast, "{\"content\":\"본문\",\"authorId\":" + victim + ",\"authorNickname\":\"위조\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.authorId").value(author))
                .andExpect(jsonPath("$.authorNickname").value("시청자"));

        assertThat(jdbc.queryForObject("SELECT author_id FROM comments", Long.class)).isEqualTo(author);
    }

    @Test
    void acceptsExactlyTheMaximumLength() throws Exception { // CM-T006
        create(broadcast, json("가".repeat(1000))).andExpect(status().isCreated());

        assertThat(commentCount()).isOne();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"content\":null}", "{\"content\":\"  \"}", "{\"content\":\"secret-input\\u0000\"}",
            "{\"content\":\"secret-input\\ud800\"}", "TOO_LONG"})
    void invalidContentIsAFieldErrorWithoutEchoingTheInput(String body) throws Exception { // CM-T006, CM-D013 (1)
        String sent = body.equals("TOO_LONG") ? json("secret-input".repeat(100)) : body;

        ResultActions result = create(broadcast, sent);

        assertProblem(result, 400, "COMMON_INVALID_INPUT");
        result.andExpect(jsonPath("$.errors.length()").value(1))
                .andExpect(jsonPath("$.errors[0].field").value("content"))
                .andExpect(jsonPath("$.errors[0].message").isNotEmpty());
        assertThat(bodyOf(result.andReturn())).doesNotContain("secret-input").doesNotContain("입력 규칙 위반");
    }

    @Test
    void malformedRequestsUseTheCommonBadRequest() throws Exception { // docs/comment/module.md 1.4
        assertProblem(create(broadcast, ""), 400, "COMMON_BAD_REQUEST");
        assertProblem(create(broadcast, "{"), 400, "COMMON_BAD_REQUEST");
        assertProblem(create("99999999999999999999", json("본문")), 400, "COMMON_BAD_REQUEST");
    }

    @Test
    void missingAndDeletedBroadcastsAreTheSameNotFound() throws Exception { // CM-T008
        assertProblem(create(Long.MAX_VALUE, json("본문")), 404, "BROADCAST_NOT_FOUND");
        assertProblem(create(insertBroadcast("ENDED", true), json("본문")), 404, "BROADCAST_NOT_FOUND");
    }

    @ParameterizedTest
    @ValueSource(strings = {"DISABLED", "PENDING", "WITHDRAWN"})
    void memberWhoIsNotActiveIsDenied(String accountStatus) throws Exception { // CM-T034
        jdbc.update("UPDATE members SET account_status = ? WHERE id = ?", accountStatus, author);

        assertProblem(create(broadcast, json("본문")), 403, "AUTH_ACCESS_DENIED");
    }

    @Test
    void missingMemberIsUnauthenticated() throws Exception { // CM-T034
        jdbc.update("DELETE FROM members WHERE id = ?", author);

        assertProblem(create(broadcast, json("본문")), 401, "AUTH_UNAUTHENTICATED");
    }

    @Test
    void memberLookupFailureIsAServerErrorNotUnauthenticated() throws Exception { // CM-T034, CM-D011 (2)
        jdbc.execute("ALTER TABLE members RENAME TO members_unavailable");
        try {
            assertInternalError(create(broadcast, json("본문")), "members");
        } finally {
            jdbc.execute("ALTER TABLE members_unavailable RENAME TO members");
        }
    }

    @Test
    void insertFailureIsNotASuccess() throws Exception { // CM-T003
        jdbc.execute("ALTER TABLE comments ADD CONSTRAINT test_insert_failure CHECK (content <> '본문')");
        try {
            assertInternalError(create(broadcast, json("본문")), "test_insert_failure");
        } finally {
            jdbc.execute("ALTER TABLE comments DROP CONSTRAINT test_insert_failure");
        }
    }

    /** INSERT는 성공하고 COMMIT에서 실패한다. 지연 제약 트리거는 커밋할 때 실행된다. */
    @Test
    void commitFailureIsNotASuccess() throws Exception { // CM-T003, CM-D012 (3)
        jdbc.execute("CREATE FUNCTION test_fail_commit() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN "
                + "RAISE EXCEPTION '" + INTERNAL_MESSAGE + "'; END $$");
        jdbc.execute("CREATE CONSTRAINT TRIGGER test_commit_failure AFTER INSERT ON comments "
                + "DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION test_fail_commit()");
        try {
            assertInsertSucceedsButCommitFails();
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).as("바깥 트랜잭션 없음").isFalse();

            ResultActions result = create(broadcast, json("본문"));

            assertInternalError(result, INTERNAL_MESSAGE);
            assertThat(Arrays.stream(result.andReturn().getResolvedException().getStackTrace()))
                    .as("서비스 트랜잭션의 커밋 단계에서 난 예외")
                    .anyMatch(frame -> frame.getClassName().equals(JpaTransactionManager.class.getName())
                            && frame.getMethodName().equals("doCommit"));
        } finally {
            jdbc.execute("DROP TRIGGER test_commit_failure ON comments");
            jdbc.execute("DROP FUNCTION test_fail_commit()");
        }
    }

    /** 장치 확인: 같은 INSERT가 트랜잭션 안에서는 1행을 넣고, 커밋할 때 실패한다. */
    private void assertInsertSucceedsButCommitFails() {
        AtomicInteger inserted = new AtomicInteger();
        assertThatThrownBy(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status ->
                inserted.set(jdbc.update("INSERT INTO comments (broadcast_id, author_id, content, version, created_at, "
                        + "updated_at) VALUES (?, ?, '장치 확인', 0, now(), now())", broadcast, author))))
                .hasStackTraceContaining(INTERNAL_MESSAGE);
        assertThat(inserted).hasValue(1);
        assertThat(commentCount()).isZero();
    }

    private void assertInternalError(ResultActions result, String internalDetail) throws Exception {
        assertProblem(result, 500, "COMMON_INTERNAL_ERROR");
        assertThat(bodyOf(result.andReturn())).doesNotContain(internalDetail);
    }

    @Test
    void htmlIsStoredAndReturnedAsPlainJsonText() throws Exception { // CM-T027
        String html = "<script>alert(1)</script>";

        create(broadcast, json(html))
                .andExpect(status().isCreated())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.content").value(html));

        assertThat(jdbc.queryForObject("SELECT content FROM comments", String.class)).isEqualTo(html);
    }

    private static String bodyOf(MvcResult result) throws Exception {
        return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }
}
