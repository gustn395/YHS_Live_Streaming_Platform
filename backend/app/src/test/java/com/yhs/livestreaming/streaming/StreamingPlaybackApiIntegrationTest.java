package com.yhs.livestreaming.streaming;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import testsupport.AppIntegrationTest;
import testsupport.RealCsrf;

/**
 * ST-T013·ST-T014·ST-T015(ST-W11 몫): 비로그인 사용자가 실제 보안 체인·PostgreSQL을 거쳐 재생 정보(ST-D031)와 송출 상태(ST-D032)를
 * 조회한다. 재생 주소의 경로는 MediaMTX read 인증(ST-D021)과 같은 조건으로 허용된다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@AppIntegrationTest
class StreamingPlaybackApiIntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Value("${streaming.publish.auth-secret}")
    private String authSecret;

    private long owner;

    @BeforeEach
    void setUp() {
        owner = jdbc.queryForObject("INSERT INTO members (username, password_hash, email, email_verified, nickname, role, "
                + "account_type, account_status, created_at, updated_at) VALUES ('owner01', 'x', 'owner@example.com', "
                + "true, '방송자', 'USER', 'LOCAL', 'ACTIVE', now(), now()) RETURNING id", Long.class);
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM stream_sessions");
        jdbc.update("DELETE FROM broadcasts");
        jdbc.update("DELETE FROM members");
    }

    // ---- 재생 정보 (ST-T013) ----

    @ParameterizedTest
    @ValueSource(strings = {"LIVE", "INTERRUPTED"})
    void anonymousGetsPlaybackUrlOfViewableBroadcast(String state) throws Exception {
        long id = insertBroadcast(state);

        assertThat(body("/api/v1/broadcasts/" + id + "/stream")).containsExactlyInAnyOrderEntriesOf(Map.of(
                "broadcastId", (int) id, "status", state,
                "playbackUrl", "https://localhost:8443/live/" + pathOf(id) + "/whep"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"READY", "ENDED"})
    void notViewableBroadcastIs200WithNullPlaybackUrl(String state) throws Exception {
        long id = insertBroadcast(state);

        Map<String, Object> body = body("/api/v1/broadcasts/" + id + "/stream");

        assertThat(body).containsOnlyKeys("broadcastId", "status", "playbackUrl");
        assertThat(body).containsEntry("status", state).containsEntry("playbackUrl", null);
    }

    // ---- 송출 상태 (ST-T014) ----

    @ParameterizedTest
    @CsvSource({"READY, CONNECTING, false", "LIVE, ACTIVE, true",
            // 서로 다른 트랜잭션이라 잠깐 어긋나도 정상 응답이다(ST-D032)
            "LIVE, CONNECTING, false", "INTERRUPTED, ACTIVE, true", "ENDED, ACTIVE, true",
            // 끝난 세션은 유효 세션이 아니다
            "LIVE, CLOSED, false"})
    void statusReportsBroadcastAndPublishSeparately(String state, String session, boolean confirmed) throws Exception {
        long id = insertBroadcast(state);
        insertSession(id, session);

        assertThat(body("/api/v1/broadcasts/" + id + "/stream/status")).containsExactlyInAnyOrderEntriesOf(
                Map.of("broadcastId", (int) id, "status", state, "publishConfirmed", confirmed));
    }

    @Test
    void sessionOfOtherBroadcastIsNotReported() throws Exception {
        long id = insertBroadcast("LIVE");
        insertSession(insertBroadcast("LIVE"), "ACTIVE");

        assertThat(body("/api/v1/broadcasts/" + id + "/stream/status")).containsEntry("publishConfirmed", false);
    }

    // ---- 오류·공개 범위 ----

    @ParameterizedTest
    @ValueSource(strings = {"/stream", "/stream/status"})
    void missingOrDeletedBroadcastIs404(String path) throws Exception {
        long deleted = insertBroadcast("READY");
        jdbc.update("UPDATE broadcasts SET deleted_at = now() WHERE id = ?", deleted);

        for (long id : new long[] {deleted, Long.MAX_VALUE}) {
            mockMvc.perform(get("/api/v1/broadcasts/" + id + path))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("BROADCAST_NOT_FOUND"));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"/stream", "/stream/status"})
    void idBeyondLongRangeIs400(String path) throws Exception {
        mockMvc.perform(get("/api/v1/broadcasts/99999999999999999999" + path))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_BAD_REQUEST"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/stream/x", "/stream/status/x", "/streams", "/start"})
    void otherGetPathsAreNotPublic(String path) throws Exception {
        long id = insertBroadcast("LIVE");

        mockMvc.perform(get("/api/v1/broadcasts/" + id + path))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_UNAUTHENTICATED"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/v1/broadcasts/abc/stream", "/api/v1/broadcasts/abc/stream/status"})
    void nonNumericIdIsNotPublic(String path) throws Exception {
        mockMvc.perform(get(path)).andExpect(status().isUnauthorized());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/stream", "/stream/status"})
    void otherMethodsAreNotPublic(String path) throws Exception {
        long id = insertBroadcast("LIVE");

        mockMvc.perform(post("/api/v1/broadcasts/" + id + path).with(RealCsrf.token(RealCsrf.issue(mockMvc))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_UNAUTHENTICATED"));
    }

    // ---- 재생 주소와 시청 인증의 일치 (ST-T015) ----

    @Test
    void playbackUrlPathIsReadableUntilBroadcastEnds() throws Exception {
        long id = insertBroadcast("LIVE");
        String url = (String) body("/api/v1/broadcasts/" + id + "/stream").get("playbackUrl");
        String path = mediaPath(url);
        assertThat(readStatus(path)).isEqualTo(204);

        jdbc.update("UPDATE broadcasts SET status = 'ENDED', ended_at = now() WHERE id = ?", id);

        assertThat(readStatus(path)).isEqualTo(403);
        assertThat(body("/api/v1/broadcasts/" + id + "/stream")).containsEntry("playbackUrl", null);
    }

    @ParameterizedTest
    @CsvSource({"READY, 403", "LIVE, 204", "INTERRUPTED, 204", "ENDED, 403"})
    void readIsAllowedExactlyWhenPlaybackUrlIsGiven(String state, int expected) throws Exception {
        long id = insertBroadcast(state);

        String url = (String) body("/api/v1/broadcasts/" + id + "/stream").get("playbackUrl");

        assertThat(url != null).isEqualTo(expected == 204);
        assertThat(readStatus(url != null ? mediaPath(url) : "live/" + pathOf(id))).isEqualTo(expected);
    }

    /** 재생 주소에서 MediaMTX 경로({@code live/<streamPathId>})를 얻는다. */
    private static String mediaPath(String playbackUrl) {
        return URI.create(playbackUrl).getPath().replaceAll("^/|/whep$", "");
    }

    private int readStatus(String path) throws Exception {
        String basic = Base64.getEncoder().encodeToString(("mediamtx:" + authSecret).getBytes(StandardCharsets.UTF_8));
        return mockMvc.perform(post("/internal/streaming/mediamtx/auth").contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Basic " + basic)
                        .content("{\"ip\":\"192.168.0.30\",\"action\":\"read\",\"path\":\"" + path
                                + "\",\"protocol\":\"webrtc\"}"))
                .andReturn().getResponse().getStatus();
    }

    private Map<String, Object> body(String path) throws Exception {
        return JsonPath.read(mockMvc.perform(get(path)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8), "$");
    }

    private String pathOf(long id) {
        return jdbc.queryForObject("SELECT stream_path_id FROM broadcasts WHERE id = ?", String.class, id);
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

    private void insertSession(long broadcastId, String status) {
        jdbc.update("INSERT INTO stream_sessions (id, broadcast_id, publisher_id, status, connection_id, credential_hash, "
                + "credential_expires_at, started_at, ended_at, version, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, "
                + "now() + interval '5 minutes', CASE WHEN ? IN ('ACTIVE', 'CLOSED') THEN now() END, "
                + "CASE WHEN ? = 'CLOSED' THEN now() END, 1, now(), now())",
                UUID.randomUUID(), broadcastId, owner, status, UUID.randomUUID().toString(), "c".repeat(64), status, status);
    }
}
