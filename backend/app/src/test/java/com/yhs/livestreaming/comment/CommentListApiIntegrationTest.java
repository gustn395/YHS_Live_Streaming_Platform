package com.yhs.livestreaming.comment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import testsupport.AppIntegrationTest;
import testsupport.RealCsrf;

/**
 * CM-T009~T013·T026(CM-W04 몫): 공개 댓글 목록 REST(CM-D014~D016). 실제 보안 체인과 PostgreSQL을 쓰고, 요청은 모두 비로그인이다. 장애는
 * 대역이 아니라 DB에서 일으킨다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@AppIntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class CommentListApiIntegrationTest {

    private static final long MISSING_MEMBER = 987_654_321L;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    private long author;
    private long broadcast;
    private int sequence;

    @BeforeEach
    void setUp() {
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

    /** 작성 시각은 기준 시각에서 minute분 뒤, 수정 시각은 작성 1초 뒤다. */
    private long insertComment(long broadcastId, long authorId, String content, int minute, boolean deleted) {
        return jdbc.queryForObject("""
                INSERT INTO comments (broadcast_id, author_id, content, version, created_at, updated_at, deleted_at)
                SELECT ?, ?, ?, 0, t, t + interval '1 second', CASE WHEN ? THEN now() END
                FROM (SELECT '2026-12-16T01:00:00.123456Z'::timestamptz + ? * interval '1 minute' AS t) x
                RETURNING id
                """, Long.class, broadcastId, authorId, content, deleted, minute);
    }

    private ResultActions list(Object broadcastId, String query) throws Exception {
        return mockMvc.perform(get("/api/v1/broadcasts/" + broadcastId + "/comments" + query));
    }

    private static String bodyOf(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private static void assertProblem(ResultActions result, int status, String code) throws Exception {
        result.andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value(code));
    }

    @Test
    void anonymousReadsStoredFieldsOfThisBroadcastOnly() throws Exception { // CM-T009
        long id = insertComment(broadcast, author, "<b>본문</b>", 0, false);
        insertComment(insertBroadcast("LIVE", false), author, "다른 방송", 1, false);

        String body = bodyOf(list(broadcast, "").andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON)));

        Map<String, Object> page = JsonPath.read(body, "$");
        assertThat(page).containsOnlyKeys("items", "page", "size", "totalElements", "totalPages")
                .containsEntry("page", 0).containsEntry("size", 20)
                .containsEntry("totalElements", 1).containsEntry("totalPages", 1);
        List<Map<String, Object>> items = JsonPath.read(body, "$.items");
        assertThat(items).hasSize(1);
        Map<String, Object> item = items.get(0);
        assertThat(item).containsOnlyKeys("id", "broadcastId", "authorId", "authorNickname", "content", "createdAt",
                        "updatedAt")
                .containsEntry("authorNickname", "시청자").containsEntry("content", "<b>본문</b>")
                .containsEntry("createdAt", "2026-12-16T01:00:00.123456Z")
                .containsEntry("updatedAt", "2026-12-16T01:00:01.123456Z");
        assertThat(((Number) item.get("id")).longValue()).isEqualTo(id);
        assertThat(((Number) item.get("broadcastId")).longValue()).isEqualTo(broadcast);
        assertThat(((Number) item.get("authorId")).longValue()).isEqualTo(author);
    }

    @ParameterizedTest
    @ValueSource(strings = {"READY", "LIVE", "INTERRUPTED", "ENDED"})
    void everyBroadcastStatusIsReadable(String broadcastStatus) throws Exception { // CM-T009
        long target = insertBroadcast(broadcastStatus, false);
        insertComment(target, author, "본문", 0, false);

        list(target, "").andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1));
    }

    @Test
    void pagesNewestFirstWithoutDeletedComments() throws Exception { // CM-T010, CM-T011
        for (int minute = 0; minute < 3; minute++) {
            insertComment(broadcast, author, "댓글 " + minute, minute, false);
        }
        insertComment(broadcast, author, "삭제됨", 9, true);

        String first = bodyOf(list(broadcast, "?page=0&size=2").andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(3)).andExpect(jsonPath("$.totalPages").value(2)));
        String last = bodyOf(list(broadcast, "?page=1&size=2").andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(3)));

        assertThat(JsonPath.<List<String>>read(first, "$.items[*].content")).containsExactly("댓글 2", "댓글 1");
        assertThat(JsonPath.<List<String>>read(last, "$.items[*].content")).containsExactly("댓글 0");
        for (String beyond : List.of("?page=2&size=2", "?page=21474836&size=100")) {
            list(broadcast, beyond).andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(0))
                    .andExpect(jsonPath("$.totalElements").value(3));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"?page=-1", "?size=0", "?size=101", "?page=2147483647&size=2", "?page=42949673&size=100"})
    void outOfRangePagingIsRejected(String query) throws Exception { // CM-T010
        assertProblem(list(broadcast, query), 400, "COMMON_INVALID_INPUT");
    }

    @Test
    void malformedNumbersUseTheCommonBadRequest() throws Exception { // docs/comment/module.md 1.4
        assertProblem(list(broadcast, "?page=abc"), 400, "COMMON_BAD_REQUEST");
        assertProblem(list(broadcast, "?size=2147483648"), 400, "COMMON_BAD_REQUEST");
        assertProblem(list("99999999999999999999", ""), 400, "COMMON_BAD_REQUEST");
    }

    @Test
    void missingAndDeletedBroadcastsAreTheSameNotFound() throws Exception { // CM-T012
        long deleted = insertBroadcast("ENDED", true);
        insertComment(deleted, author, "숨겨진 댓글", 0, false);

        assertProblem(list(Long.MAX_VALUE, ""), 404, "BROADCAST_NOT_FOUND");
        ResultActions result = list(deleted, "");
        assertProblem(result, 404, "BROADCAST_NOT_FOUND");
        assertThat(bodyOf(result)).doesNotContain("숨겨진 댓글");
    }

    @Test
    void withdrawnAndDisabledAuthorsShowTheirStoredNickname() throws Exception { // CM-T013
        long withdrawn = insertMember("withdrawn01", "탈퇴한 회원", "WITHDRAWN");
        long disabled = insertMember("disabled01", "정지 회원", "DISABLED");
        insertComment(broadcast, withdrawn, "하나", 0, false);
        insertComment(broadcast, disabled, "둘", 1, false);
        insertComment(broadcast, author, "셋", 2, false);

        String body = bodyOf(list(broadcast, "").andExpect(status().isOk()));

        assertThat(JsonPath.<List<String>>read(body, "$.items[*].authorNickname"))
                .containsExactly("시청자", "정지 회원", "탈퇴한 회원");
    }

    @Test
    void missingAuthorIsAServerErrorLoggedOnceWithIds(CapturedOutput output) throws Exception { // CM-T013, CM-D015 (4)
        insertComment(broadcast, MISSING_MEMBER, "본문", 0, false);

        ResultActions result = list(broadcast, "");

        assertProblem(result, 500, "COMMON_INTERNAL_ERROR");
        assertThat(bodyOf(result)).doesNotContain("author not found").doesNotContain(String.valueOf(MISSING_MEMBER));
        // 전역 예외 처리만 기록한다. 서비스가 같은 오류를 중복해 남기지 않는다
        assertThat(output.getAll().lines().filter(line -> line.contains(" ERROR "))).hasSize(1);
        assertThat(output.getAll()).contains("comment author not found: broadcastId=" + broadcast)
                .contains("authorId=" + MISSING_MEMBER);
    }

    @Test
    void memberLookupFailureIsAServerErrorNotAMissingAuthor(CapturedOutput output) throws Exception { // CM-D015 (5)
        insertComment(broadcast, author, "본문", 0, false);
        jdbc.execute("ALTER TABLE members RENAME TO members_unavailable");
        try {
            ResultActions result = list(broadcast, "");

            assertProblem(result, 500, "COMMON_INTERNAL_ERROR");
            assertThat(bodyOf(result)).doesNotContain("members");
        } finally {
            jdbc.execute("ALTER TABLE members_unavailable RENAME TO members");
        }
        assertThat(output.getAll()).contains("relation \"members\" does not exist") // 500의 원인이 회원 조회 실패다
                .doesNotContain("comment author not found");
    }

    /** 목록 GET만 공개다. CSRF를 갖춰도 다른 메서드와 하위 경로는 인증에서 막힌다. */
    @ParameterizedTest
    @CsvSource({"GET,'',200", "POST,'',401", "PUT,'',401", "PATCH,'',401", "DELETE,'',401", "HEAD,'',401", "GET,/,401",
            "GET,/1,401", "PATCH,/1,401", "DELETE,/1,401"})
    void onlyTheListGetIsPublic(String method, String suffix, int expected) throws Exception { // CM-T026
        String csrf = RealCsrf.issue(mockMvc);

        mockMvc.perform(request(HttpMethod.valueOf(method), "/api/v1/broadcasts/" + broadcast + "/comments" + suffix)
                        .with(RealCsrf.token(csrf)).contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"본문\"}"))
                .andExpect(status().is(expected));

        assertThat(jdbc.queryForObject("SELECT count(*) FROM comments", Integer.class)).isZero();
    }

    @Test
    void nonNumericBroadcastPathIsNotPublic() throws Exception { // CM-T026
        list("me", "").andExpect(status().isUnauthorized());
    }

    @Test
    void writingStillNeedsCsrf() throws Exception { // CM-T026
        assertProblem(mockMvc.perform(request(HttpMethod.POST, "/api/v1/broadcasts/" + broadcast + "/comments")
                .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"본문\"}")), 403, "AUTH_CSRF_INVALID");
    }
}
