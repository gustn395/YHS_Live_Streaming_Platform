package com.yhs.livestreaming.broadcast;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static testsupport.TestAuthentications.member;

import jakarta.servlet.http.Cookie;
import java.util.Map;
import java.util.UUID;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import testsupport.AppIntegrationTest;
import testsupport.RealCsrf;

/** BC-T008~T013: 실제 보안 체인·PostgreSQL을 거치고 요청 트랜잭션 종료 후 저장 결과를 확인한다. */
@SpringBootTest
@AutoConfigureMockMvc
@AppIntegrationTest
class BroadcastMutationApiIntegrationTest {

    private static final String BROADCASTS = "/api/v1/broadcasts";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    private String csrf;
    private long owner;

    @BeforeEach
    void setUp() throws Exception {
        csrf = RealCsrf.issue(mockMvc);
        owner = insertMember("owner01");
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM broadcasts");
        jdbc.update("DELETE FROM members");
    }

    @ParameterizedTest
    @ValueSource(strings = {"READY", "LIVE", "INTERRUPTED", "ENDED"})
    void ownerUpdatesTitleAndDescriptionInEveryActiveState(String state) throws Exception {
        long id = insertBroadcast(state);
        Map<String, Object> before = row(id);

        mockMvc.perform(update(id, "{\"title\":\"  새 제목  \",\"description\":\" 새 설명 \"}")
                        .with(member(owner)).with(RealCsrf.token(csrf)))
                .andExpect(status().isNoContent()).andExpect(content().string(""));

        Map<String, Object> after = row(id);
        assertThat(after.get("title")).isEqualTo("새 제목");
        assertThat(after.get("description")).isEqualTo("새 설명");
        assertThat(after.get("version")).isEqualTo(1L);
        assertThat(after.get("updated_at")).isNotEqualTo(before.get("updated_at"));
        assertThat(after).containsAllEntriesOf(immutableFields(before));
    }

    @Test
    void updateIgnoresAnExpectedMemberIdField() throws Exception { // GL-T028, G-D026 (3)(6): 대상 밖 API는 모르는 필드로 무시
        long id = insertBroadcast("READY");

        mockMvc.perform(update(id, "{\"title\":\"새 제목\",\"expectedMemberId\":" + (owner + 1) + "}")
                        .with(member(owner)).with(RealCsrf.token(csrf)))
                .andExpect(status().isNoContent());

        assertThat(row(id).get("title")).isEqualTo("새 제목");
    }

    @Test
    void normalizedIdenticalUpdatePreservesVersionAndUpdatedAt() throws Exception {
        long id = insertBroadcast("READY");
        Map<String, Object> before = row(id);

        mockMvc.perform(update(id, "{\"title\":\" 기존 제목 \",\"description\":\" 기존 설명 \"}")
                        .with(member(owner)).with(RealCsrf.token(csrf)))
                .andExpect(status().isNoContent()).andExpect(content().string(""));

        assertThat(row(id)).isEqualTo(before);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"title\":\"제목\"}", "{\"title\":\"제목\",\"description\":null}",
            "{\"title\":\"제목\",\"description\":\" \\n\\t \"}"})
    void omittedNullAndBlankDescriptionRemoveStoredDescription(String body) throws Exception {
        long id = insertBroadcast("READY");

        mockMvc.perform(update(id, body).with(member(owner)).with(RealCsrf.token(csrf)))
                .andExpect(status().isNoContent());

        assertThat(row(id).get("description")).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"description\":\"설명\"}", "{\"title\":null}", "{\"title\":\"  \"}"})
    void missingNullAndBlankTitleRejectWithoutChangingData(String body) throws Exception {
        long id = insertBroadcast("READY");
        Map<String, Object> before = row(id);

        mockMvc.perform(update(id, body).with(member(owner)).with(RealCsrf.token(csrf)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_INVALID_INPUT"));

        assertThat(row(id)).isEqualTo(before);
    }

    @Test
    void bodyCannotChangeOwnershipStateOrIdentifiers() throws Exception {
        long id = insertBroadcast("READY");
        Map<String, Object> before = row(id);

        mockMvc.perform(update(id, """
                        {"title":"새 제목","ownerId":9999,"id":9999,"status":"LIVE",
                         "streamPathId":"forged","activeStreamSessionId":"00000000-0000-0000-0000-000000000001",
                         "deletedAt":"2026-12-03T00:00:00Z","version":9999}
                        """).with(member(owner)).with(RealCsrf.token(csrf)))
                .andExpect(status().isNoContent());

        assertThat(row(id)).containsAllEntriesOf(immutableFields(before));
        assertThat(row(id).get("version")).isEqualTo(1L);
    }

    @ParameterizedTest
    @ValueSource(strings = {"READY", "ENDED"})
    void allowedDeleteIsSoftAndHiddenAndCannotBeRepeated(String state) throws Exception {
        long id = insertBroadcast(state);
        Map<String, Object> memberBefore = jdbc.queryForMap("SELECT * FROM members WHERE id = ?", owner);

        mockMvc.perform(delete(BROADCASTS + "/" + id).with(member(owner)).with(RealCsrf.token(csrf)))
                .andExpect(status().isNoContent()).andExpect(content().string(""));

        Map<String, Object> deleted = row(id);
        assertThat(deleted.get("deleted_at")).isNotNull();
        assertThat(deleted.get("status")).isEqualTo(state);
        assertThat(deleted.get("version")).isEqualTo(1L);
        mockMvc.perform(get(BROADCASTS + "/" + id)).andExpect(status().isNotFound());
        mockMvc.perform(get(BROADCASTS + "/me").with(member(owner)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(0));
        mockMvc.perform(delete(BROADCASTS + "/" + id).with(member(owner)).with(RealCsrf.token(csrf)))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("BROADCAST_NOT_FOUND"));

        assertThat(row(id)).isEqualTo(deleted);
        assertThat(jdbc.queryForMap("SELECT * FROM members WHERE id = ?", owner)).isEqualTo(memberBefore);
    }

    @ParameterizedTest
    @ValueSource(strings = {"LIVE", "INTERRUPTED"})
    void broadcastingStatesCannotBeDeleted(String state) throws Exception {
        long id = insertBroadcast(state);
        Map<String, Object> before = row(id);

        mockMvc.perform(delete(BROADCASTS + "/" + id).with(member(owner)).with(RealCsrf.token(csrf)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("BROADCAST_DELETE_NOT_ALLOWED"));

        assertThat(row(id)).isEqualTo(before);
    }

    @ParameterizedTest
    @ValueSource(strings = {"PATCH", "DELETE"})
    void lookupBeforeOwnershipAndOwnershipBeforeState(String method) throws Exception {
        long other = insertMember("other01");
        long live = insertBroadcast("LIVE");
        long deleted = insertBroadcast("READY");
        jdbc.update("UPDATE broadcasts SET deleted_at = now() WHERE id = ?", deleted);
        Map<String, Object> before = row(live);

        mockMvc.perform(mutation(method, live).with(member(other)).with(RealCsrf.token(csrf)))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("AUTH_ACCESS_DENIED"));
        for (long missing : new long[] {deleted, deleted + 1000}) {
            mockMvc.perform(mutation(method, missing).with(member(other)).with(RealCsrf.token(csrf)))
                    .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("BROADCAST_NOT_FOUND"));
        }

        assertThat(row(live)).isEqualTo(before);
    }

    @ParameterizedTest
    @ValueSource(strings = {"PATCH", "DELETE"})
    void anonymousWithValidCsrfIsUnauthorized(String method) throws Exception {
        long id = insertBroadcast("READY");
        Map<String, Object> before = row(id);

        mockMvc.perform(mutation(method, id).with(RealCsrf.token(csrf)))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("AUTH_UNAUTHENTICATED"));

        assertThat(row(id)).isEqualTo(before);
    }

    @ParameterizedTest
    @ValueSource(strings = {"PATCH", "DELETE"})
    void missingAndMismatchedCsrfRejectWithoutChangingData(String method) throws Exception {
        long id = insertBroadcast("READY");
        Map<String, Object> before = row(id);

        mockMvc.perform(mutation(method, id).with(member(owner)))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("AUTH_CSRF_INVALID"));
        mockMvc.perform(mutation(method, id).with(member(owner))
                        .cookie(new Cookie(RealCsrf.COOKIE, csrf)).header(RealCsrf.HEADER, "mismatch"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("AUTH_CSRF_INVALID"));

        assertThat(row(id)).isEqualTo(before);
    }

    private long insertMember(String username) {
        return jdbc.queryForObject("INSERT INTO members (username, password_hash, email, email_verified, nickname, role, "
                + "account_type, account_status, created_at, updated_at) VALUES (?, 'x', ?, true, ?, 'USER', 'LOCAL', "
                + "'ACTIVE', now(), now()) RETURNING id", Long.class, username, username + "@example.com", username);
    }

    private long insertBroadcast(String state) {
        long id = jdbc.queryForObject("INSERT INTO broadcasts (owner_id, title, description, stream_path_id, status, "
                + "version, created_at, updated_at) VALUES (?, '기존 제목', '기존 설명', ?, 'READY', 0, "
                + "TIMESTAMPTZ '2026-12-01 00:00:00+00', TIMESTAMPTZ '2026-12-01 00:00:00+00') RETURNING id",
                Long.class, owner, UUID.randomUUID().toString().replace("-", ""));
        if (!state.equals("READY")) {
            jdbc.update("UPDATE broadcasts SET status = ?, active_stream_session_id = ?, "
                    + "started_at = TIMESTAMPTZ '2026-12-01 01:00:00+00', "
                    + "interrupted_at = CASE WHEN ? = 'INTERRUPTED' THEN TIMESTAMPTZ '2026-12-01 01:01:00+00' END, "
                    + "reconnect_deadline_at = CASE WHEN ? = 'INTERRUPTED' THEN TIMESTAMPTZ '2026-12-01 01:04:00+00' END, "
                    + "ended_at = CASE WHEN ? = 'ENDED' THEN TIMESTAMPTZ '2026-12-01 01:02:00+00' END WHERE id = ?",
                    state, UUID.randomUUID(), state, state, state, id);
        }
        return id;
    }

    private Map<String, Object> row(long id) {
        return jdbc.queryForMap("SELECT * FROM broadcasts WHERE id = ?", id);
    }

    private Map<String, Object> immutableFields(Map<String, Object> row) {
        Map<String, Object> fields = new java.util.HashMap<>(row);
        for (String mutable : new String[] {"title", "description", "version", "updated_at"}) {
            fields.remove(mutable);
        }
        return fields;
    }

    private MockHttpServletRequestBuilder update(long id, String json) {
        return patch(BROADCASTS + "/" + id).contentType(MediaType.APPLICATION_JSON).content(json);
    }

    private MockHttpServletRequestBuilder mutation(String method, long id) {
        return method.equals("PATCH") ? update(id, "{\"title\":\"변경\"}") : delete(BROADCASTS + "/" + id);
    }
}
