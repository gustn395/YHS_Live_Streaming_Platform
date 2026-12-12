package com.yhs.livestreaming.streaming;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import testsupport.AppIntegrationTest;
import testsupport.RealCsrf;

/**
 * ST-T026·ST-T052·ST-T028(ST-W15 몫): 비로그인 사용자가 실제 보안 체인·PostgreSQL을 거쳐 시청자 수(ST-D045~ST-D047)를 조회한다.
 * MediaMTX Control API는 로컬 HTTP 스텁이 대신한다. 방송마다 캐시 항목이 다르므로 테스트마다 새 방송을 만든다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@AppIntegrationTest
class StreamingViewerCountApiIntegrationTest {

    private static final HttpServer MEDIA_SERVER = startMediaServer();
    private static final List<String> REQUESTED = new CopyOnWriteArrayList<>();
    private static volatile int responseStatus = 500;
    private static volatile String responseBody = "{\"status\":\"error\",\"error\":\"not configured\"}";

    @DynamicPropertySource
    static void mediaMtx(DynamicPropertyRegistry registry) {
        registry.add("streaming.mediamtx.api-base-url", () -> "http://127.0.0.1:" + MEDIA_SERVER.getAddress().getPort());
    }

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;

    private long owner;

    @BeforeEach
    void setUp() {
        REQUESTED.clear();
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

    @AfterAll
    static void stopMediaServer() {
        MEDIA_SERVER.stop(0);
    }

    @ParameterizedTest
    @ValueSource(strings = {"LIVE", "INTERRUPTED"})
    void anonymousGetsCountOfEstablishedViewersOfThatPath(String state) throws Exception {
        long id = insertBroadcast(state);
        String path = pathOf(id);
        UUID viewer = UUID.randomUUID();
        mediaServerAnswers(200, "{\"itemCount\":4,\"pageCount\":1,\"items\":[" + viewer(viewer, path, true) + ","
                + viewer(UUID.randomUUID(), path, true) + "," + viewer(UUID.randomUUID(), path, false) + ","
                + viewer(UUID.randomUUID(), "fedcba9876543210fedcba9876543210", true) + "]}");

        assertThat(body("/api/v1/broadcasts/" + id + "/viewers"))
                .containsExactlyInAnyOrderEntriesOf(Map.of("broadcastId", (int) id, "viewerCount", 2));
        assertThat(REQUESTED).containsExactly("/v3/webrtc/sessions/list?itemsPerPage=100&page=0");
    }

    @ParameterizedTest
    @ValueSource(strings = {"READY", "ENDED"})
    void notViewableBroadcastIsZeroWithoutAskingMediaServer(String state) throws Exception {
        long id = insertBroadcast(state);

        assertThat(body("/api/v1/broadcasts/" + id + "/viewers")).containsEntry("viewerCount", 0);
        assertThat(REQUESTED).isEmpty();
    }

    @Test
    void mediaServerOutageIs200WithNullCount() throws Exception {
        long id = insertBroadcast("LIVE");
        mediaServerAnswers(503, "{\"status\":\"error\",\"error\":\"boom\"}");

        Map<String, Object> body = body("/api/v1/broadcasts/" + id + "/viewers");
        assertThat(body).containsOnlyKeys("broadcastId", "viewerCount");
        assertThat(body).containsEntry("viewerCount", null);
    }

    @Test
    void countIsCachedButEndedBroadcastIsZeroAtOnce() throws Exception {
        long id = insertBroadcast("LIVE");
        mediaServerAnswers(200, "{\"itemCount\":1,\"pageCount\":1,\"items\":[" + viewer(UUID.randomUUID(), pathOf(id), true)
                + "]}");
        assertThat(body("/api/v1/broadcasts/" + id + "/viewers")).containsEntry("viewerCount", 1);
        assertThat(body("/api/v1/broadcasts/" + id + "/viewers")).containsEntry("viewerCount", 1);
        assertThat(REQUESTED).hasSize(1);

        jdbc.update("UPDATE broadcasts SET status = 'ENDED', ended_at = now() WHERE id = ?", id);

        assertThat(body("/api/v1/broadcasts/" + id + "/viewers")).containsEntry("viewerCount", 0);
        assertThat(REQUESTED).hasSize(1);
    }

    @Test
    void streamStatusIsUnchanged() throws Exception {
        long id = insertBroadcast("LIVE");

        assertThat(body("/api/v1/broadcasts/" + id + "/stream/status"))
                .containsOnlyKeys("broadcastId", "status", "publishConfirmed");
        assertThat(REQUESTED).isEmpty();
    }

    @Test
    void missingOrDeletedBroadcastIs404() throws Exception {
        long deleted = insertBroadcast("READY");
        jdbc.update("UPDATE broadcasts SET deleted_at = now() WHERE id = ?", deleted);

        for (long id : new long[] {deleted, Long.MAX_VALUE}) {
            mockMvc.perform(get("/api/v1/broadcasts/" + id + "/viewers"))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("BROADCAST_NOT_FOUND"));
        }
    }

    @Test
    void idBeyondLongRangeIs400() throws Exception {
        mockMvc.perform(get("/api/v1/broadcasts/99999999999999999999/viewers"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_BAD_REQUEST"));
    }

    @Test
    void onlyNumericGetIsPublic() throws Exception {
        long id = insertBroadcast("LIVE");

        mockMvc.perform(get("/api/v1/broadcasts/abc/viewers")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/broadcasts/" + id + "/viewers/x")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/broadcasts/" + id + "/viewers").with(RealCsrf.token(RealCsrf.issue(mockMvc))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_UNAUTHENTICATED"));
    }

    private static void mediaServerAnswers(int status, String body) {
        responseStatus = status;
        responseBody = body;
    }

    private static String viewer(UUID id, String path, boolean established) {
        return "{\"id\":\"" + id + "\",\"peerConnectionEstablished\":" + established + ",\"state\":\"read\","
                + "\"path\":\"live/" + path + "\",\"query\":\"\"}";
    }

    private Map<String, Object> body(String path) throws Exception {
        return new HashMap<>(JsonPath.read(mockMvc.perform(get(path)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8), "$"));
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

    private static HttpServer startMediaServer() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                REQUESTED.add(exchange.getRequestURI().toString());
                byte[] bytes = responseBody.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(responseStatus, bytes.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(bytes);
                }
            });
            server.start();
            return server;
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}
