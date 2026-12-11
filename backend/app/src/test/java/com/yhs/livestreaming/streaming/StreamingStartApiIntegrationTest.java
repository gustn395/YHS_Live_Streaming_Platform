package com.yhs.livestreaming.streaming;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static testsupport.TestAuthentications.member;

import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import testsupport.AppIntegrationTest;
import testsupport.RealCsrf;

/**
 * ST-T001·ST-T002: 송출 준비 API가 실제 보안 체인(쿠키 인증·CSRF)·PostgreSQL을 거쳐 PREPARING 세션과 자격증명을 만든다. 자격증명
 * 원문은 응답 본문에만 있고 DB에는 SHA-256 해시만, 응답은 {@code Cache-Control: no-store}다(ST-D020 (1)). 방송은 LIVE가 되지 않는다.
 * 거부 응답은 ST-D023 (1)이다. 응답에 {@code streamPathId} 필드가 없다(ST-D022).
 */
@SpringBootTest
@AutoConfigureMockMvc
@AppIntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class StreamingStartApiIntegrationTest {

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
        jdbc.update("DELETE FROM stream_sessions");
        jdbc.update("DELETE FROM broadcasts");
        jdbc.update("DELETE FROM members");
    }

    @Test
    void ownerStartsReadyBroadcastAndReceivesOneTimeCredential(CapturedOutput output) throws Exception {
        long id = insertBroadcast("READY");
        String pathId = pathOf(id);

        String body = mockMvc.perform(start(id).with(member(owner)).with(RealCsrf.token(csrf)))
                .andExpect(status().isCreated())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.broadcastId").value(id))
                .andExpect(jsonPath("$.publishUrl").value("https://localhost:8443/live/" + pathId + "/whip"))
                .andExpect(jsonPath("$.streamPathId").doesNotExist())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        String credential = JsonPath.read(body, "$.publishCredential");
        UUID sessionId = UUID.fromString(JsonPath.read(body, "$.streamSessionId"));
        assertThat(credential).matches("[A-Za-z0-9_-]{43}");
        assertThat((String) JsonPath.read(body, "$.credentialExpiresAt")).isNotBlank();

        Map<String, Object> session = jdbc.queryForMap("SELECT * FROM stream_sessions WHERE id = ?", sessionId);
        assertThat(session.get("status")).isEqualTo("PREPARING");
        assertThat(session.get("broadcast_id")).isEqualTo(id);
        assertThat(session.get("publisher_id")).isEqualTo(owner);
        assertThat(session.get("credential_hash")).isEqualTo(sha256(credential));
        // 응답 만료 시각과 DB 저장 값이 마이크로초까지 같다(CodeRabbit R6)
        assertThat(jdbc.queryForObject("SELECT credential_expires_at FROM stream_sessions WHERE id = ?",
                java.time.OffsetDateTime.class, sessionId).toInstant())
                .isEqualTo(java.time.Instant.parse(JsonPath.read(body, "$.credentialExpiresAt")));
        assertThat(jdbc.queryForList("SELECT credential_hash FROM stream_sessions", String.class))
                .doesNotContain(credential);
        assertThat(statusOf(id)).isEqualTo("READY");
        assertThat(output.getAll()).doesNotContain(credential);
    }

    @Test
    void secondStartReplacesPreparingSession() throws Exception {
        long id = insertBroadcast("READY");
        mockMvc.perform(start(id).with(member(owner)).with(RealCsrf.token(csrf))).andExpect(status().isCreated());

        mockMvc.perform(start(id).with(member(owner)).with(RealCsrf.token(csrf))).andExpect(status().isCreated());

        List<String> statuses = jdbc.queryForList("SELECT status FROM stream_sessions ORDER BY created_at, status",
                String.class);
        assertThat(statuses).containsExactlyInAnyOrder("CLOSED", "PREPARING");
    }

    @Test
    void unauthenticatedIs401() throws Exception {
        long id = insertBroadcast("READY");

        mockMvc.perform(start(id).with(RealCsrf.token(csrf)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_UNAUTHENTICATED"));
        assertNoSession();
    }

    @Test
    void missingCsrfIs403() throws Exception {
        long id = insertBroadcast("READY");

        mockMvc.perform(start(id).with(member(owner)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_CSRF_INVALID"));
        assertNoSession();
    }

    @Test
    void otherMemberIs403() throws Exception {
        long id = insertBroadcast("READY");
        long other = insertMember("other01");

        mockMvc.perform(start(id).with(member(other)).with(RealCsrf.token(csrf)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_ACCESS_DENIED"));
        assertNoSession();
    }

    @Test
    void missingOrDeletedBroadcastIs404() throws Exception {
        long deleted = insertBroadcast("READY");
        jdbc.update("UPDATE broadcasts SET deleted_at = now() WHERE id = ?", deleted);

        for (long id : new long[] {deleted, Long.MAX_VALUE}) {
            mockMvc.perform(start(id).with(member(owner)).with(RealCsrf.token(csrf)))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("BROADCAST_NOT_FOUND"));
        }
        assertNoSession();
    }

    @ParameterizedTest
    @ValueSource(strings = {"LIVE", "INTERRUPTED", "ENDED"})
    void notReadyBroadcastIs409NotStartable(String state) throws Exception {
        long id = insertBroadcast(state);

        mockMvc.perform(start(id).with(member(owner)).with(RealCsrf.token(csrf)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STREAM_NOT_STARTABLE"));
        assertNoSession();
    }

    @Test
    void connectingSessionIs409InUse() throws Exception {
        long id = insertBroadcast("READY");
        jdbc.update("INSERT INTO stream_sessions (id, broadcast_id, publisher_id, status, connection_id, credential_hash, "
                + "credential_expires_at, version, created_at, updated_at) VALUES (?, ?, ?, 'CONNECTING', ?, ?, "
                + "now() + interval '5 minutes', 1, now(), now())", UUID.randomUUID(), id, owner,
                UUID.randomUUID().toString(), "c".repeat(64));

        mockMvc.perform(start(id).with(member(owner)).with(RealCsrf.token(csrf)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STREAM_SESSION_IN_USE"));
        assertThat(jdbc.queryForList("SELECT status FROM stream_sessions", String.class)).containsExactly("CONNECTING");
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder start(long id) {
        return post("/api/v1/broadcasts/" + id + "/start");
    }

    private void assertNoSession() {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM stream_sessions", Long.class)).isZero();
    }

    private String statusOf(long id) {
        return jdbc.queryForObject("SELECT status FROM broadcasts WHERE id = ?", String.class, id);
    }

    private String pathOf(long id) {
        return jdbc.queryForObject("SELECT stream_path_id FROM broadcasts WHERE id = ?", String.class, id);
    }

    private long insertMember(String username) {
        return jdbc.queryForObject("INSERT INTO members (username, password_hash, email, email_verified, nickname, role, "
                + "account_type, account_status, created_at, updated_at) VALUES (?, 'x', ?, true, ?, 'USER', 'LOCAL', "
                + "'ACTIVE', now(), now()) RETURNING id", Long.class, username, username + "@example.com", username);
    }

    private long insertBroadcast(String state) {
        long id = jdbc.queryForObject("INSERT INTO broadcasts (owner_id, title, stream_path_id, status, version, "
                + "created_at, updated_at) VALUES (?, '제목', ?, 'READY', 0, now(), now()) RETURNING id", Long.class,
                owner, UUID.randomUUID().toString().replace("-", ""));
        if (!state.equals("READY")) {
            jdbc.update("UPDATE broadcasts SET status = ?, active_stream_session_id = ?, started_at = now(), "
                    + "interrupted_at = CASE WHEN ? = 'INTERRUPTED' THEN now() END, "
                    + "reconnect_deadline_at = CASE WHEN ? = 'INTERRUPTED' THEN now() + interval '3 minutes' END, "
                    + "ended_at = CASE WHEN ? = 'ENDED' THEN now() END WHERE id = ?",
                    state, UUID.randomUUID(), state, state, state, id);
        }
        return id;
    }

    private static String sha256(String value) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.US_ASCII)));
    }
}
