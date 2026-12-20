package com.yhs.livestreaming.broadcast;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static testsupport.TestAuthentications.member;

import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import testsupport.AppIntegrationTest;
import testsupport.ExpectedMemberBodies;
import testsupport.RealCsrf;

/**
 * BC-T001·T002·T004·T005·T040: 방송 생성·상세·내 방송 REST(BC-D024~D027). 실제 보안 체인(공개 경로·인증·CSRF)과
 * PostgreSQL을 쓴다. 테스트 메서드에 트랜잭션이 없으므로 각 요청의 서비스 트랜잭션은 요청이 끝날 때 커밋·롤백이 확정된다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@AppIntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class BroadcastApiIntegrationTest {

    private static final String BROADCASTS = "/api/v1/broadcasts";
    private static final String ME = BROADCASTS + "/me";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    private String csrf;

    @BeforeEach
    void issueCsrf() throws Exception {
        csrf = RealCsrf.issue(mockMvc);
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM broadcasts");
        jdbc.update("DELETE FROM members");
    }

    private long insertMember(String username, String nickname) {
        return jdbc.queryForObject("INSERT INTO members (username, password_hash, email, email_verified, nickname, role, "
                + "account_type, account_status, created_at, updated_at) VALUES (?, 'x', ?, true, ?, 'USER', 'LOCAL', "
                + "'ACTIVE', now(), now()) RETURNING id", Long.class, username, username + "@example.com", nickname);
    }

    /** 도메인을 거치지 않는 READY 방송 Fixture(BC-D014). */
    private long insertBroadcast(long ownerId, String title, String pathId) {
        return jdbc.queryForObject("INSERT INTO broadcasts (owner_id, title, stream_path_id, status, version, created_at, "
                + "updated_at) VALUES (?, ?, ?, 'READY', 0, now(), now()) RETURNING id", Long.class, ownerId, title, pathId);
    }

    private void markDeleted(long id) {
        jdbc.update("UPDATE broadcasts SET deleted_at = now() WHERE id = ?", id);
    }

    private int broadcastCount() {
        return jdbc.queryForObject("SELECT count(*) FROM broadcasts", Integer.class);
    }

    private MockHttpServletRequestBuilder createRequest(String json) {
        return post(BROADCASTS).contentType(MediaType.APPLICATION_JSON).content(json);
    }

    /** 제목만 있는 정상 생성 본문. 예상 memberId는 화면이 확인한 회원이다(BC-D077 (1)). */
    private static String titleOnly(long expectedMemberId) {
        return "{\"title\":\"제목\",\"expectedMemberId\":" + expectedMemberId + "}";
    }

    @Test
    void ownerCreatesReadyBroadcast() throws Exception { // BC-T001
        long owner = insertMember("owner01", "방송자");

        String body = mockMvc.perform(createRequest("""
                        {"title":"  개발 라이브 ","description":" Spring Boot 방송 ","expectedMemberId":%d}""".formatted(owner))
                        .with(member(owner)).with(RealCsrf.token(csrf)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ownerId").value(owner))
                .andExpect(jsonPath("$.ownerNickname").value("방송자"))
                .andExpect(jsonPath("$.title").value("개발 라이브"))
                .andExpect(jsonPath("$.description").value("Spring Boot 방송"))
                .andExpect(jsonPath("$.status").value("READY"))
                .andExpect(jsonPath("$.createdAt").isNotEmpty())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        long id = ((Number) JsonPath.read(body, "$.id")).longValue();
        Map<String, Object> json = JsonPath.parse(body).read("$");
        assertThat(json).containsOnlyKeys("id", "ownerId", "ownerNickname", "title", "description", "status",
                "startedAt", "interruptedAt", "reconnectDeadlineAt", "endedAt", "createdAt");
        Map<String, Object> row = jdbc.queryForMap("SELECT owner_id, title, description, status, stream_path_id "
                + "FROM broadcasts WHERE id = ?", id);
        assertThat(row.get("owner_id")).isEqualTo(owner);
        assertThat(row.get("title")).isEqualTo("개발 라이브");
        assertThat(row.get("description")).isEqualTo("Spring Boot 방송");
        assertThat(row.get("status")).isEqualTo("READY");
        assertThat((String) row.get("stream_path_id")).matches("[0-9a-f]{32}");
        assertThat(body).doesNotContain((String) row.get("stream_path_id"));
    }

    @Test
    void mismatchedExpectedMemberIsAConflictAndSavesNothing() throws Exception { // BC-T079, BC-D077 (1)
        long owner = insertMember("owner01", "방송자");
        long other = insertMember("other01", "다른 회원");

        mockMvc.perform(createRequest(titleOnly(other))
                        .with(member(owner)).with(RealCsrf.token(csrf)))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)) // G-D026 (5)
                .andExpect(jsonPath("$.code").value("MEMBER_EXPECTED_MEMBER_MISMATCH"))
                .andExpect(jsonPath("$.status").value(409));

        assertThat(jdbc.queryForObject("SELECT count(*) FROM broadcasts", Integer.class)).isZero();
    }

    @Test
    void missingOrMalformedExpectedMemberIdIsBadRequestAndSavesNothing() throws Exception { // BC-T079, G-D026 (6)
        long owner = insertMember("owner01", "방송자");
        // "{}"는 지금 클라이언트(필드 없음)의 요청이다
        for (Map.Entry<String, String> body : ExpectedMemberBodies.malformed(owner, "\"title\":\"제목\"").entrySet()) {
            mockMvc.perform(createRequest(body.getKey()).with(member(owner)).with(RealCsrf.token(csrf)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value(body.getValue()));
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM broadcasts", Integer.class)).isZero();
    }

    @Test
    void createReturnsLocationOfNewBroadcast() throws Exception { // BC-T001
        long owner = insertMember("owner01", "방송자");

        String location = mockMvc.perform(createRequest(titleOnly(owner))
                        .with(member(owner)).with(RealCsrf.token(csrf)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.description").isEmpty())
                .andReturn().getResponse().getHeader("Location");

        long id = jdbc.queryForObject("SELECT id FROM broadcasts", Long.class);
        assertThat(location).endsWith(BROADCASTS + "/" + id);
    }

    @Test
    void ownerIdInBodyIsIgnored() throws Exception { // BC-T001 위변조 방지
        long owner = insertMember("owner01", "방송자");
        long victim = insertMember("victim01", "다른 회원");

        mockMvc.perform(createRequest("{\"title\":\"제목\",\"ownerId\":" + victim
                        + ",\"expectedMemberId\":" + owner + "}")
                        .with(member(owner)).with(RealCsrf.token(csrf)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ownerId").value(owner));

        assertThat(jdbc.queryForObject("SELECT owner_id FROM broadcasts", Long.class)).isEqualTo(owner);
    }

    @Test
    void anonymousCreateIsUnauthenticated() throws Exception { // BC-T002
        mockMvc.perform(createRequest(titleOnly(1L)).with(RealCsrf.token(csrf)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_UNAUTHENTICATED"));

        assertThat(broadcastCount()).isZero();
    }

    @Test
    void createWithoutCsrfIsForbidden() throws Exception { // BC-T002
        long owner = insertMember("owner01", "방송자");

        mockMvc.perform(createRequest(titleOnly(owner)).with(member(owner)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_CSRF_INVALID"));

        assertThat(broadcastCount()).isZero();
    }

    @Test
    void invalidInputIsRejectedWithFieldErrors() throws Exception { // BC-T003(웹 계층 연결, 규칙 경계는 BroadcastCreateRequestTest)
        long owner = insertMember("owner01", "방송자");

        mockMvc.perform(createRequest("{\"title\":\"   \",\"description\":\"" + "가".repeat(501)
                        + "\",\"expectedMemberId\":" + owner + "}")
                        .with(member(owner)).with(RealCsrf.token(csrf)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_INVALID_INPUT"))
                .andExpect(jsonPath("$.errors[?(@.field == 'title')]").exists())
                .andExpect(jsonPath("$.errors[?(@.field == 'description')]").exists());

        assertThat(broadcastCount()).isZero();
    }

    @Test
    void anonymousCanReadDetail() throws Exception { // BC-T004
        long owner = insertMember("owner01", "방송자");
        long id = insertBroadcast(owner, "공개 방송", "a".repeat(32));

        String body = mockMvc.perform(get(BROADCASTS + "/" + id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.ownerId").value(owner))
                .andExpect(jsonPath("$.ownerNickname").value("방송자"))
                .andExpect(jsonPath("$.title").value("공개 방송"))
                .andExpect(jsonPath("$.status").value("READY"))
                .andExpect(jsonPath("$.startedAt").isEmpty())
                .andExpect(jsonPath("$.reconnectDeadlineAt").isEmpty())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(body).doesNotContain("a".repeat(32)).doesNotContain("streamPathId");
        // 비는 값도 키를 넣어 보낸다(OpenAPI 스냅샷의 required·nullable 근거, RF-D021)
        assertThat(body).contains("\"startedAt\":null", "\"endedAt\":null", "\"description\":null");
    }

    @Test
    void withdrawnOwnerNicknameComesFromMember() throws Exception { // BC-T004(BC-D011)
        long owner = insertMember("owner01", "방송자");
        jdbc.update("UPDATE members SET account_status = 'WITHDRAWN', username = NULL, password_hash = NULL, "
                + "email = 'withdrawn-' || id || '@withdrawn.invalid', nickname = '탈퇴한 회원', email_verified = false "
                + "WHERE id = ?", owner);
        long id = insertBroadcast(owner, "방송", "a".repeat(32));

        mockMvc.perform(get(BROADCASTS + "/" + id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ownerNickname").value("탈퇴한 회원"));
    }

    @Test
    void missingAndDeletedBroadcastsAreNotFound() throws Exception { // BC-T004(BC-D026)
        long owner = insertMember("owner01", "방송자");
        long deleted = insertBroadcast(owner, "삭제 방송", "a".repeat(32));
        markDeleted(deleted);

        mockMvc.perform(get(BROADCASTS + "/" + deleted))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("BROADCAST_NOT_FOUND"));
        mockMvc.perform(get(BROADCASTS + "/" + (deleted + 1000)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("BROADCAST_NOT_FOUND"));
    }

    @Test
    void publicPathIsLimitedToNumericDetail() throws Exception { // BC-D026 공개 경로 경계
        mockMvc.perform(get(ME))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_UNAUTHENTICATED"));
        mockMvc.perform(get(BROADCASTS + "/abc"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get(BROADCASTS + "/1/anything"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void myBroadcastsListsOnlyOwnActiveBroadcasts() throws Exception { // BC-T005
        long owner = insertMember("owner01", "방송자");
        long other = insertMember("other01", "다른 회원");
        long older = insertBroadcast(owner, "이전", "1".repeat(32));
        long tieLow = insertBroadcast(owner, "같은 시각 1", "2".repeat(32));
        long tieHigh = insertBroadcast(owner, "같은 시각 2", "3".repeat(32));
        long deleted = insertBroadcast(owner, "삭제", "4".repeat(32));
        insertBroadcast(other, "타인", "5".repeat(32));
        markDeleted(deleted);
        jdbc.update("UPDATE broadcasts SET created_at = TIMESTAMPTZ '2026-12-02 01:00:00+00' WHERE id = ?", older);
        jdbc.update("UPDATE broadcasts SET created_at = TIMESTAMPTZ '2026-12-02 02:00:00+00' WHERE id IN (?, ?, ?)",
                tieLow, tieHigh, deleted);

        String body = mockMvc.perform(get(ME).with(member(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.totalPages").value(1))
                .andExpect(jsonPath("$.items.length()").value(3))
                .andExpect(jsonPath("$.items[0].id").value(tieHigh))
                .andExpect(jsonPath("$.items[1].id").value(tieLow))
                .andExpect(jsonPath("$.items[2].id").value(older))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        Map<String, Object> item = JsonPath.parse(body).read("$.items[0]");
        assertThat(item).containsOnlyKeys("id", "ownerId", "title", "description", "status", "startedAt",
                "interruptedAt", "reconnectDeadlineAt", "endedAt", "createdAt");
    }

    @Test
    void myBroadcastsPagesAndLastPage() throws Exception { // BC-T005
        long owner = insertMember("owner01", "방송자");
        long first = insertBroadcast(owner, "1", "1".repeat(32));
        insertBroadcast(owner, "2", "2".repeat(32));
        insertBroadcast(owner, "3", "3".repeat(32));
        jdbc.update("UPDATE broadcasts SET created_at = TIMESTAMPTZ '2026-12-02 01:00:00+00' WHERE id = ?", first);

        mockMvc.perform(get(ME).param("page", "1").param("size", "2").with(member(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.size").value(2))
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(first));
        mockMvc.perform(get(ME).param("page", "2").param("size", "2").with(member(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0));
        mockMvc.perform(get(ME).param("size", "100").with(member(owner)))
                .andExpect(status().isOk());
    }

    @Test
    void myBroadcastsRejectsOutOfRangePaging() throws Exception { // BC-T005(BC-D025)
        long owner = insertMember("owner01", "방송자");
        String[][] invalid = {{"-1", "20"}, {"0", "0"}, {"0", "101"}, {"21474837", "100"}};
        for (String[] paging : invalid) {
            mockMvc.perform(get(ME).param("page", paging[0]).param("size", paging[1]).with(member(owner)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("COMMON_INVALID_INPUT"));
        }
        // page×size = 21474836×100 = 2147483600 ≤ Integer.MAX_VALUE는 허용
        mockMvc.perform(get(ME).param("page", "21474836").param("size", "100").with(member(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0));
    }

    /** ERROR 레벨의 global 처리기 로그와, 그 예외 메시지의 broadcastId·ownerId(BC-D027). */
    private static void assertOwnerMissingErrorLogged(CapturedOutput output, String broadcastIdPattern) {
        assertThat(output.getAll())
                .containsPattern(Pattern.compile("\\bERROR\\b[^\\n]*GlobalExceptionHandler[^\\n]*처리하지 않은 예외"))
                .containsPattern(Pattern.compile("IllegalStateException: broadcast owner not found: broadcastId="
                        + broadcastIdPattern + ", ownerId=987654"));
    }

    @Test
    void detailFailsWhenOwnerIsMissing(CapturedOutput output) throws Exception { // BC-T040
        long id = insertBroadcast(987654L, "소유자 없음", "a".repeat(32));

        mockMvc.perform(get(BROADCASTS + "/" + id))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("COMMON_INTERNAL_ERROR"));

        assertOwnerMissingErrorLogged(output, Long.toString(id));
    }

    @Test
    void createRollsBackWhenOwnerIsMissing(CapturedOutput output) throws Exception { // BC-T040
        mockMvc.perform(createRequest(titleOnly(987654L)).with(member(987654L)).with(RealCsrf.token(csrf)))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("COMMON_INTERNAL_ERROR"));

        // 요청이 끝난 뒤(서비스 트랜잭션 종료 뒤) 별도 연결로 확인한다
        assertThat(broadcastCount()).isZero();
        // 저장 전에 소유자 회원 행 잠금에서 판정하므로(BC-D068 (2)) 방송 ID가 아직 없다
        assertOwnerMissingErrorLogged(output, "none");
    }

    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "DISABLED", "WITHDRAWN"})
    void inactiveOwnerCannotCreate(String accountStatus) throws Exception { // BC-T070
        long owner = insertMember("owner01", "방송자");
        setStatus(owner, accountStatus);

        mockMvc.perform(createRequest(titleOnly(owner)).with(member(owner)).with(RealCsrf.token(csrf)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_ACCESS_DENIED"));

        assertThat(broadcastCount()).isZero();
    }

    /** 상태별 필수 열(MB-D045 ③: 탈퇴는 username·password_hash NULL, 예약 이메일)을 맞춰 바꾼다. */
    private void setStatus(long id, String accountStatus) {
        if ("WITHDRAWN".equals(accountStatus)) {
            jdbc.update("UPDATE members SET account_status = 'WITHDRAWN', username = NULL, password_hash = NULL, "
                    + "email = 'withdrawn-' || id || '@withdrawn.invalid', email_verified = false WHERE id = ?", id);
        } else {
            jdbc.update("UPDATE members SET account_status = ? WHERE id = ?", accountStatus, id);
        }
    }
}
