package com.yhs.livestreaming.broadcast;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.yhs.livestreaming.member.app.api.MemberQueryApi;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import testsupport.AppIntegrationTest;
import testsupport.RealCsrf;

/**
 * BC-T006·BC-T007: 공개 목록 REST(BC-D031~BC-D033). 실제 보안 체인과 PostgreSQL을 쓴다. 노출·정렬·검색 SQL의 세부 경계는
 * BroadcastRepositoryAdapterTest가, 성능은 BroadcastPublicListPlanTest(BC-T042)가 확인한다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@AppIntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class BroadcastPublicListApiIntegrationTest {

    private static final String BROADCASTS = "/api/v1/broadcasts";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @MockitoSpyBean
    private MemberQueryApi members;

    private int pathSeq;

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

    /** 도메인을 거치지 않는 방송 Fixture(BC-D014). 상태별 필수 열을 채운다(BC-D022). startedSeconds가 클수록 최근 시작. */
    private long insertBroadcast(long ownerId, String title, String status, int startedSeconds) {
        return jdbc.queryForObject("""
                INSERT INTO broadcasts (owner_id, title, description, stream_path_id, status, active_stream_session_id,
                    started_at, interrupted_at, reconnect_deadline_at, ended_at, version, created_at, updated_at)
                SELECT ?, ?, '설명', ?, s, CASE WHEN s = 'READY' THEN NULL ELSE gen_random_uuid() END,
                       CASE WHEN s = 'READY' THEN NULL ELSE t END,
                       CASE WHEN s = 'INTERRUPTED' THEN t + interval '1 second' END,
                       CASE WHEN s = 'INTERRUPTED' THEN t + interval '181 seconds' END,
                       CASE WHEN s = 'ENDED' THEN t + interval '1 second' END,
                       0, now(), now()
                FROM (SELECT ?::varchar AS s, TIMESTAMPTZ '2026-12-04 00:00:00+00' + ? * interval '1 second' AS t) x
                RETURNING id
                """, Long.class, ownerId, title, String.format("%032d", ++pathSeq), status, startedSeconds);
    }

    private String getList(String query) throws Exception {
        return mockMvc.perform(get(BROADCASTS + query))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    @Test
    void anonymousSeesOnlyLiveAndInterruptedWithoutDescription() throws Exception { // BC-T006
        long owner = insertMember("owner01", "방송자");
        long live = insertBroadcast(owner, "라이브", "LIVE", 1);
        long interrupted = insertBroadcast(owner, "중단", "INTERRUPTED", 100);
        insertBroadcast(owner, "준비", "READY", 0);
        insertBroadcast(owner, "종료", "ENDED", 200);

        String body = getList("");

        List<Number> ids = JsonPath.read(body, "$.items[*].id");
        assertThat(ids.stream().map(Number::longValue)).containsExactly(live, interrupted);
        assertThat(JsonPath.<List<String>>read(body, "$.items[*].status")).containsExactly("LIVE", "INTERRUPTED");
        assertThat(JsonPath.<List<String>>read(body, "$.items[*].ownerNickname")).containsOnly("방송자");
        Map<String, Object> item = JsonPath.read(body, "$.items[1]");
        assertThat(item).containsOnlyKeys("id", "ownerId", "ownerNickname", "title", "status", "startedAt",
                "interruptedAt", "reconnectDeadlineAt", "endedAt", "createdAt");
        assertThat(item.get("reconnectDeadlineAt")).isNotNull();
        Map<String, Object> page = JsonPath.read(body, "$");
        assertThat(page).containsOnlyKeys("items", "page", "size", "totalElements", "totalPages");
        assertThat(JsonPath.<Integer>read(body, "$.page")).isZero();
        assertThat(JsonPath.<Integer>read(body, "$.size")).isEqualTo(20);
        assertThat(JsonPath.<Integer>read(body, "$.totalElements")).isEqualTo(2);
    }

    @Test
    void keywordIsStrippedAndBlankKeywordIsIgnored() throws Exception { // BC-T007(BC-D032)
        long owner = insertMember("owner01", "방송자");
        long java = insertBroadcast(owner, "Java 라이브", "LIVE", 1);
        insertBroadcast(owner, "다른 방송", "LIVE", 2);

        List<Number> searched = JsonPath.read(search("  jAVA  "), "$.items[*].id");
        assertThat(searched.stream().map(Number::longValue)).containsExactly(java);
        assertThat(JsonPath.<Integer>read(search("   "), "$.totalElements")).isEqualTo(2);
        assertThat(JsonPath.<Integer>read(search("%"), "$.totalElements")).isZero();
    }

    private String search(String keyword) throws Exception {
        return mockMvc.perform(get(BROADCASTS).param("keyword", keyword))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    @Test
    void invalidKeywordIsRejected() throws Exception { // BC-T007(BC-D032)
        for (String keyword : List.of("가".repeat(151), "a\u0007b", "a​b")) {
            mockMvc.perform(get(BROADCASTS).param("keyword", keyword))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("COMMON_INVALID_INPUT"));
        }
        // 경계: 150자(보조 평면 문자도 1자)는 통과
        mockMvc.perform(get(BROADCASTS).param("keyword", "😀".repeat(150)))
                .andExpect(status().isOk());
    }

    @Test
    void outOfRangePagingIsRejected() throws Exception { // BC-T007(BC-D033)
        for (String query : List.of("?page=-1", "?size=0", "?size=101",
                "?page=" + Integer.MAX_VALUE + "&size=2")) {
            mockMvc.perform(get(BROADCASTS + query))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("COMMON_INVALID_INPUT"));
        }
    }

    @Test
    void pagesThroughToLastAndEmptyPage() throws Exception { // BC-T007
        long owner = insertMember("owner01", "방송자");
        for (int i = 0; i < 3; i++) {
            insertBroadcast(owner, "방송 " + i, "LIVE", i);
        }

        String last = getList("?page=1&size=2");
        assertThat(JsonPath.<List<?>>read(last, "$.items")).hasSize(1);
        assertThat(JsonPath.<Integer>read(last, "$.totalPages")).isEqualTo(2);
        assertThat(JsonPath.<List<?>>read(getList("?page=5&size=2"), "$.items")).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void ownerNicknamesAreFetchedOnceForDistinctOwners() throws Exception { // BC-T006(BC-D033)
        long a = insertMember("owner01", "방송자A");
        long b = insertMember("owner02", "방송자B");
        insertBroadcast(a, "1", "LIVE", 1);
        insertBroadcast(a, "2", "LIVE", 2);
        insertBroadcast(b, "3", "INTERRUPTED", 3);
        insertBroadcast(a, "4", "INTERRUPTED", 4);

        getList("");

        ArgumentCaptor<Collection<Long>> ids = ArgumentCaptor.forClass(Collection.class);
        verify(members, times(1)).findAllByIds(ids.capture());
        assertThat(ids.getValue()).containsExactlyInAnyOrder(a, b);
    }

    @Test
    void emptyPageSkipsNicknameLookup() throws Exception { // BC-T006(BC-D033)
        long owner = insertMember("owner01", "방송자");
        insertBroadcast(owner, "준비", "READY", 0);

        assertThat(JsonPath.<List<?>>read(getList(""), "$.items")).isEmpty();
        verify(members, never()).findAllByIds(anyCollection());
    }

    @Test
    void listFailsWhenOwnerIsMissing(CapturedOutput output) throws Exception { // BC-T006(BC-D033, BC-D027)
        long id = insertBroadcast(987654L, "소유자 없음", "LIVE", 1);

        mockMvc.perform(get(BROADCASTS))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("COMMON_INTERNAL_ERROR"));

        assertThat(output.getAll())
                .containsPattern(Pattern.compile("\\bERROR\\b[^\\n]*GlobalExceptionHandler[^\\n]*처리하지 않은 예외"))
                .containsPattern(Pattern.compile("IllegalStateException: broadcast owner not found: broadcastId="
                        + id + ", ownerId=987654"));
    }

    @Test
    void createOnSamePathStillRequiresAuthentication() throws Exception { // BC-D031 공개 경로는 GET만
        mockMvc.perform(post(BROADCASTS).contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"제목\"}")
                        .with(RealCsrf.token(csrf)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_UNAUTHENTICATED"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM broadcasts", Integer.class)).isZero();
    }
}
