package com.yhs.livestreaming.comment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static testsupport.TestAuthentications.member;

import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import testsupport.AppIntegrationTest;
import testsupport.RealCsrf;

/**
 * CM-T006·T014~T022·T026·T036: 댓글 수정·삭제 REST(CM-D017~CM-D020). 실제 보안 체인과 PostgreSQL을 쓰고 서비스 트랜잭션은 요청마다
 * 실제로 커밋·롤백된다.
 *
 * <p>충돌과 저장 장애는 테스트 전용 트리거로 일으켜 <b>예외의 응답 변환</b>만 본다. 요청을 동시에 보내는 검증이 아니며 실제 경쟁은
 * CM-BE-05(CM-T017·CM-T025)가 맡는다. 트리거는 이 클래스가 만들고 테스트가 끝날 때마다 지운다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@AppIntegrationTest
class CommentChangeApiIntegrationTest {

    private static final String INTERNAL_MESSAGE = "internal-db-detail";
    private static final String EDITED = "{\"content\":\"수정\"}";

    private enum Change {
        EDIT, DELETE
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    private String csrf;
    private long author;
    private long other;
    private long broadcast;
    private long comment;
    private int sequence;

    @BeforeEach
    void setUp() throws Exception {
        csrf = RealCsrf.issue(mockMvc);
        author = insertMember("viewer01", "시청자", "ACTIVE");
        other = insertMember("owner01", "방송 소유자", "ACTIVE");
        broadcast = insertBroadcast("READY", false);
        comment = insertComment(broadcast, false);
    }

    @AfterEach
    void cleanUp() {
        dropTestTriggers();
        jdbc.update("DELETE FROM comments");
        jdbc.update("DELETE FROM broadcasts");
        jdbc.update("DELETE FROM members");
    }

    private long insertMember(String username, String nickname, String status) {
        return jdbc.queryForObject("INSERT INTO members (username, password_hash, email, email_verified, nickname, role, "
                + "account_type, account_status, created_at, updated_at) VALUES (?, 'x', ?, true, ?, 'USER', 'LOCAL', "
                + "?, now(), now()) RETURNING id", Long.class, username, username + "@example.com", nickname, status);
    }

    /** 도메인을 거치지 않는 상태별 방송 Fixture(BC-D014). 소유자는 {@link #other}다. */
    private long insertBroadcast(String status, boolean deleted) {
        return jdbc.queryForObject("""
                INSERT INTO broadcasts (owner_id, title, stream_path_id, status, active_stream_session_id, started_at,
                    interrupted_at, reconnect_deadline_at, ended_at, deleted_at, version, created_at, updated_at)
                SELECT ?, '방송', ?, s, CASE WHEN s = 'READY' THEN NULL ELSE gen_random_uuid() END,
                       CASE WHEN s = 'READY' THEN NULL ELSE t END,
                       CASE WHEN s = 'INTERRUPTED' THEN t + interval '1 second' END,
                       CASE WHEN s = 'INTERRUPTED' THEN now() + interval '1 hour' END,
                       CASE WHEN s = 'ENDED' THEN t + interval '1 second' END,
                       CASE WHEN ? THEN now() END, 0, now(), now()
                FROM (SELECT ?::varchar AS s, now() - interval '1 hour' AS t) x
                RETURNING id
                """, Long.class, other, String.format("%032d", ++sequence), deleted, status);
    }

    private long insertComment(long broadcastId, boolean deleted) {
        return jdbc.queryForObject("INSERT INTO comments (broadcast_id, author_id, content, version, created_at, "
                + "updated_at, deleted_at) VALUES (?, ?, '처음', 3, now() - interval '2 hours', now() - interval '1 hour', "
                + "CASE WHEN ? THEN now() - interval '1 hour' END) RETURNING id", Long.class, broadcastId, author, deleted);
    }

    /** 행 전체와 xmin. PostgreSQL은 UPDATE마다 xmin을 바꾸므로 같으면 UPDATE가 없었거나 롤백됐다. */
    private Map<String, Object> row(long commentId) {
        return jdbc.queryForMap("SELECT *, xmin::text AS row_version FROM comments WHERE id = ?", commentId);
    }

    private Instant stored(String column) {
        return jdbc.queryForObject("SELECT " + column + " FROM comments WHERE id = ?", OffsetDateTime.class, comment)
                .toInstant();
    }

    private MockHttpServletRequestBuilder call(Change change, Object broadcastId, Object commentId, String body) {
        MockHttpServletRequestBuilder request = request(change == Change.EDIT ? HttpMethod.PATCH : HttpMethod.DELETE,
                "/api/v1/broadcasts/" + broadcastId + "/comments/" + commentId);
        return change == Change.EDIT ? request.contentType(MediaType.APPLICATION_JSON).content(body) : request;
    }

    private ResultActions perform(Change change, Object broadcastId, Object commentId, long memberId) throws Exception {
        return mockMvc.perform(call(change, broadcastId, commentId, EDITED).with(member(memberId)).with(RealCsrf.token(csrf)));
    }

    private ResultActions perform(Change change) throws Exception {
        return perform(change, broadcast, comment, author);
    }

    private ResultActions edit(String body) throws Exception {
        return mockMvc.perform(call(Change.EDIT, broadcast, comment, body).with(member(author)).with(RealCsrf.token(csrf)));
    }

    private static void assertProblem(ResultActions result, int status, String code) throws Exception {
        result.andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value(code));
    }

    private static String bodyOf(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    @Test
    void editReturnsTheStoredCommentWithTheSevenFields() throws Exception { // CM-T014
        Map<String, Object> before = row(comment);

        String body = bodyOf(edit("{\"content\":\"  첫 줄\\r\\n둘째 줄 \"}").andExpect(status().isOk()));

        Map<String, Object> json = JsonPath.parse(body).read("$");
        Map<String, Object> after = row(comment);
        assertThat(json).containsOnlyKeys("id", "broadcastId", "authorId", "authorNickname", "content", "createdAt",
                "updatedAt");
        assertThat(((Number) json.get("id")).longValue()).isEqualTo(comment);
        assertThat(((Number) json.get("broadcastId")).longValue()).isEqualTo(broadcast);
        assertThat(((Number) json.get("authorId")).longValue()).isEqualTo(author);
        assertThat(json.get("authorNickname")).isEqualTo("시청자");
        assertThat(json.get("content")).isEqualTo("첫 줄\n둘째 줄").isEqualTo(after.get("content"));
        assertThat(Instant.parse((String) json.get("createdAt"))).isEqualTo(stored("created_at"));
        assertThat(Instant.parse((String) json.get("updatedAt"))).isEqualTo(stored("updated_at"));
        assertThat(after.get("created_at")).isEqualTo(before.get("created_at"));
        assertThat(after.get("updated_at")).isNotEqualTo(before.get("updated_at"));
        assertThat(after.get("version")).isEqualTo(4L);
        assertThat(after.get("deleted_at")).isNull();
    }

    @Test
    void sameNormalizedContentSucceedsWithoutAnUpdate() throws Exception { // CM-T014, CM-D017 (3)
        Map<String, Object> before = row(comment);

        String body = bodyOf(edit("{\"content\":\" 처음\\r\\n\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.content").value("처음"))
                .andExpect(jsonPath("$.authorNickname").value("시청자")));

        assertThat(Instant.parse(JsonPath.read(body, "$.updatedAt"))).isEqualTo(stored("updated_at"));
        assertThat(row(comment)).isEqualTo(before);
    }

    @Test
    void onlyTheContentIsTakenFromTheBody() throws Exception { // CM-D003, CM-D017 (1)
        edit("{\"content\":\"수정\",\"authorId\":" + other + ",\"broadcastId\":1,\"version\":0,\"authorNickname\":\"위조\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.authorId").value(author))
                .andExpect(jsonPath("$.authorNickname").value("시청자"));

        assertThat(row(comment)).containsEntry("author_id", author).containsEntry("broadcast_id", broadcast)
                .containsEntry("version", 4L);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"content\":null}", "{\"content\":\"  \"}", "{\"content\":\"secret-input\\u0000\"}",
            "TOO_LONG"})
    void invalidContentIsAFieldErrorAndChangesNothing(String body) throws Exception { // CM-T006
        Map<String, Object> before = row(comment);

        ResultActions result = edit(body.equals("TOO_LONG") ? "{\"content\":\"" + "가".repeat(1001) + "\"}" : body);

        assertProblem(result, 400, "COMMON_INVALID_INPUT");
        result.andExpect(jsonPath("$.errors.length()").value(1)).andExpect(jsonPath("$.errors[0].field").value("content"));
        assertThat(bodyOf(result)).doesNotContain("secret-input");
        assertThat(row(comment)).isEqualTo(before);
    }

    @Test
    void malformedRequestsUseTheCommonBadRequest() throws Exception { // docs/comment/module.md 1.4
        Map<String, Object> before = row(comment);

        assertProblem(edit(""), 400, "COMMON_BAD_REQUEST");
        assertProblem(edit("{"), 400, "COMMON_BAD_REQUEST");
        for (Change change : Change.values()) {
            assertProblem(perform(change, broadcast, "99999999999999999999", author), 400, "COMMON_BAD_REQUEST");
            assertProblem(perform(change, "99999999999999999999", comment, author), 400, "COMMON_BAD_REQUEST");
        }
        assertThat(row(comment)).isEqualTo(before);
    }

    @Test
    void deleteIsLogicalAndKeepsTheContent() throws Exception { // CM-T018
        perform(Change.DELETE).andExpect(status().isNoContent()).andExpect(content().string(""));

        Map<String, Object> after = row(comment);
        assertThat(after.get("deleted_at")).isNotNull();
        assertThat(after).containsEntry("content", "처음").containsEntry("version", 4L);
    }

    @Test
    void repeatedDeletionSucceedsWithoutAnUpdate() throws Exception { // CM-T020
        perform(Change.DELETE).andExpect(status().isNoContent());
        Map<String, Object> deleted = row(comment);

        perform(Change.DELETE).andExpect(status().isNoContent());

        assertThat(row(comment)).isEqualTo(deleted);
    }

    @Test
    void deletedCommentCannotBeEditedByTheAuthor() throws Exception { // CM-T016
        long deleted = insertComment(broadcast, true);
        Map<String, Object> before = row(deleted);

        assertProblem(perform(Change.EDIT, broadcast, deleted, author), 404, "COMMENT_NOT_FOUND");

        assertThat(row(deleted)).isEqualTo(before);
    }

    @ParameterizedTest
    @EnumSource(Change.class)
    void otherMembersIncludingTheBroadcastOwnerAreDenied(Change change) throws Exception { // CM-T015, CM-T019
        long stranger = insertMember("stranger", "다른 회원", "ACTIVE");
        long deleted = insertComment(broadcast, true);
        Map<String, Object> before = row(comment);
        Map<String, Object> deletedBefore = row(deleted);

        for (long memberId : new long[] {other, stranger}) {
            assertProblem(perform(change, broadcast, comment, memberId), 403, "AUTH_ACCESS_DENIED");
            assertProblem(perform(change, broadcast, deleted, memberId), 403, "AUTH_ACCESS_DENIED"); // 삭제 여부를 알리지 않는다
        }

        assertThat(row(comment)).isEqualTo(before);
        assertThat(row(deleted)).isEqualTo(deletedBefore);
    }

    @ParameterizedTest
    @EnumSource(Change.class)
    void missingCommentAndCommentOfAnotherBroadcastAreTheSameNotFound(Change change) throws Exception { // CM-T021
        long anotherBroadcast = insertBroadcast("READY", false);
        Map<String, Object> before = row(comment);

        assertProblem(perform(change, broadcast, Long.MAX_VALUE, author), 404, "COMMENT_NOT_FOUND");
        assertProblem(perform(change, anotherBroadcast, comment, author), 404, "COMMENT_NOT_FOUND");

        assertThat(row(comment)).isEqualTo(before);
    }

    @ParameterizedTest
    @ValueSource(strings = {"READY", "LIVE", "INTERRUPTED", "ENDED"})
    void everyBroadcastStatusAllowsEditAndDelete(String broadcastStatus) throws Exception { // CM-T022
        long target = insertBroadcast(broadcastStatus, false);
        long targetComment = insertComment(target, false);

        perform(Change.EDIT, target, targetComment, author).andExpect(status().isOk());
        assertThat(row(targetComment)).containsEntry("content", "수정");
        perform(Change.DELETE, target, targetComment, author).andExpect(status().isNoContent());
        assertThat(row(targetComment).get("deleted_at")).isNotNull();
    }

    @ParameterizedTest
    @EnumSource(Change.class)
    void missingAndDeletedBroadcastsAreTheSameNotFound(Change change) throws Exception { // CM-T022
        long deletedBroadcast = insertBroadcast("ENDED", true);
        long hidden = insertComment(deletedBroadcast, false);
        Map<String, Object> before = row(hidden);

        assertProblem(perform(change, deletedBroadcast, hidden, author), 404, "BROADCAST_NOT_FOUND");
        assertProblem(perform(change, Long.MAX_VALUE, comment, author), 404, "BROADCAST_NOT_FOUND");

        assertThat(row(hidden)).isEqualTo(before);
    }

    @ParameterizedTest
    @EnumSource(Change.class)
    void authenticationAndCsrfFailuresMatchTheCreateApi(Change change) throws Exception { // CM-T026
        Map<String, Object> before = row(comment);

        assertProblem(mockMvc.perform(call(change, broadcast, comment, EDITED).with(RealCsrf.token(csrf))), 401,
                "AUTH_UNAUTHENTICATED");
        assertProblem(mockMvc.perform(call(change, broadcast, comment, EDITED)), 403, "AUTH_CSRF_INVALID");
        assertProblem(mockMvc.perform(call(change, broadcast, comment, EDITED).with(member(author))), 403,
                "AUTH_CSRF_INVALID");
        assertProblem(mockMvc.perform(call(change, broadcast, comment, EDITED).with(member(author))
                .cookie(new Cookie(RealCsrf.COOKIE, csrf)).header(RealCsrf.HEADER, "mismatch")), 403, "AUTH_CSRF_INVALID");

        assertThat(row(comment)).isEqualTo(before);
    }

    @ParameterizedTest
    @CsvSource({"EDIT,DISABLED", "EDIT,PENDING", "EDIT,WITHDRAWN", "DELETE,DISABLED", "DELETE,PENDING", "DELETE,WITHDRAWN"})
    void memberWhoIsNotActiveIsDenied(Change change, String accountStatus) throws Exception { // CM-T036
        jdbc.update("UPDATE members SET account_status = ? WHERE id = ?", accountStatus, author);
        Map<String, Object> before = row(comment);

        assertProblem(perform(change), 403, "AUTH_ACCESS_DENIED");

        assertThat(row(comment)).isEqualTo(before);
    }

    @ParameterizedTest
    @EnumSource(Change.class)
    void missingMemberIsUnauthenticated(Change change) throws Exception { // CM-T036
        jdbc.update("DELETE FROM members WHERE id = ?", author);
        Map<String, Object> before = row(comment);

        assertProblem(perform(change), 401, "AUTH_UNAUTHENTICATED");

        assertThat(row(comment)).isEqualTo(before);
    }

    @ParameterizedTest
    @EnumSource(Change.class)
    void memberLookupFailureIsAServerError(Change change) throws Exception { // CM-T036
        Map<String, Object> before = row(comment);
        jdbc.execute("ALTER TABLE members RENAME TO members_unavailable");
        try {
            ResultActions result = perform(change);

            assertProblem(result, 500, "COMMON_INTERNAL_ERROR");
            assertThat(bodyOf(result)).doesNotContain("members");
        } finally {
            jdbc.execute("ALTER TABLE members_unavailable RENAME TO members");
        }
        assertThat(row(comment)).isEqualTo(before);
    }

    /** UPDATE가 0행을 바꾸면 Hibernate는 다른 트랜잭션이 버전을 올린 것과 같은 예외를 낸다. 수정은 flush, 삭제는 커밋에서 난다. */
    @ParameterizedTest
    @CsvSource({"EDIT,false", "DELETE,true"})
    void optimisticLockFailureAtFlushOrCommitIsAConflict(Change change, boolean atCommit) throws Exception { // CM-T017
        Map<String, Object> before = row(comment);
        createTrigger("BEFORE UPDATE", "RETURN NULL;");

        ResultActions result = perform(change);

        assertProblem(result, 409, "COMMENT_CHANGE_CONFLICT");
        Exception failure = result.andReturn().getResolvedException();
        assertThat(failure).isInstanceOf(ObjectOptimisticLockingFailureException.class);
        assertThat(failedInCommit(failure)).isEqualTo(atCommit);
        assertThat(row(comment)).isEqualTo(before);
    }

    private static boolean failedInCommit(Exception failure) {
        return Arrays.stream(failure.getStackTrace()).anyMatch(frame ->
                frame.getClassName().equals(JpaTransactionManager.class.getName()) && frame.getMethodName().equals("doCommit"));
    }

    /** 교착 상태·잠금 대기 초과처럼 충돌과 비슷한 저장 장애도 409가 아니다(CM-D017 (4)). */
    @ParameterizedTest
    @CsvSource({"EDIT,40P01", "EDIT,55P03", "EDIT,23514", "DELETE,40P01", "DELETE,55P03", "DELETE,23514"})
    void otherStorageFailuresAreNotConflicts(Change change, String sqlState) throws Exception { // CM-T017
        Map<String, Object> before = row(comment);
        createTrigger("BEFORE UPDATE", "RAISE EXCEPTION '" + INTERNAL_MESSAGE + "' USING ERRCODE = '" + sqlState + "';");

        ResultActions result = perform(change);

        assertInternalError(result);
        assertThat(row(comment)).isEqualTo(before);
    }

    /** UPDATE는 성공하고 COMMIT에서 실패한다. 지연 제약 트리거는 커밋할 때 실행된다. */
    @ParameterizedTest
    @EnumSource(Change.class)
    void commitFailureIsNeitherASuccessNorAConflict(Change change) throws Exception { // CM-T014, CM-T017, CM-T018
        Map<String, Object> before = row(comment);
        createTrigger("DEFERRED", "RAISE EXCEPTION '" + INTERNAL_MESSAGE + "';");

        ResultActions result = perform(change);

        assertInternalError(result);
        assertThat(failedInCommit(result.andReturn().getResolvedException())).isTrue();
        assertThat(row(comment)).isEqualTo(before);
    }

    private void assertInternalError(ResultActions result) throws Exception {
        assertProblem(result, 500, "COMMON_INTERNAL_ERROR");
        assertThat(result.andReturn().getResolvedException()).hasStackTraceContaining(INTERNAL_MESSAGE); // 트리거가 낸 장애다
        assertThat(bodyOf(result)).doesNotContain(INTERNAL_MESSAGE);
    }

    /** 삭제 충돌로 409를 받은 뒤의 재요청. 먼저 커밋한 삭제는 동시 요청이 아니라 따로 만든 상태다. */
    @Test
    void deletingAgainAfterAConflictSucceedsWhenAlreadyDeleted() throws Exception { // CM-T020, CM-D018 (6)
        createTrigger("BEFORE UPDATE", "RETURN NULL;");
        assertProblem(perform(Change.DELETE), 409, "COMMENT_CHANGE_CONFLICT");
        dropTestTriggers();
        jdbc.update("UPDATE comments SET deleted_at = now(), updated_at = now(), version = version + 1 WHERE id = ?", comment);
        Map<String, Object> deletedByTheWinner = row(comment);

        perform(Change.DELETE).andExpect(status().isNoContent());
        assertThat(row(comment)).isEqualTo(deletedByTheWinner);

        // 이미 삭제됐어도 선행 판정을 통과하지 못하면 204가 아니다
        assertProblem(perform(Change.DELETE, broadcast, comment, other), 403, "AUTH_ACCESS_DENIED");
        jdbc.update("UPDATE broadcasts SET deleted_at = now() WHERE id = ?", broadcast);
        assertProblem(perform(Change.DELETE), 404, "BROADCAST_NOT_FOUND");
        assertThat(row(comment)).isEqualTo(deletedByTheWinner);
    }

    /** 테스트 전용 트리거. 운영 마이그레이션에는 없고 {@link #cleanUp()}이 실패한 테스트 뒤에도 지운다. */
    private void createTrigger(String timing, String body) {
        jdbc.execute("CREATE FUNCTION test_comment_change() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN " + body + " END $$");
        jdbc.execute(timing.equals("DEFERRED")
                ? "CREATE CONSTRAINT TRIGGER test_comment_change AFTER UPDATE ON comments DEFERRABLE INITIALLY DEFERRED "
                        + "FOR EACH ROW EXECUTE FUNCTION test_comment_change()"
                : "CREATE TRIGGER test_comment_change " + timing + " ON comments FOR EACH ROW "
                        + "EXECUTE FUNCTION test_comment_change()");
    }

    private void dropTestTriggers() {
        jdbc.execute("DROP FUNCTION IF EXISTS test_comment_change() CASCADE"); // 트리거도 함께 지워진다
    }
}
