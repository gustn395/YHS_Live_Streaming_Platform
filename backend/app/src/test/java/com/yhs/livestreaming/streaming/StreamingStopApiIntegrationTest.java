package com.yhs.livestreaming.streaming;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static testsupport.TestAuthentications.member;

import com.jayway.jsonpath.JsonPath;
import com.sun.net.httpserver.HttpServer;
import com.yhs.livestreaming.broadcast.app.api.BroadcastTransitionApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastTransitionResult;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import testsupport.AppIntegrationTest;
import testsupport.RealCsrf;

/**
 * 종료 API를 실제 보안 체인·broadcast·PostgreSQL로 확인한다. ST-T006(종료 세션의 자격증명), ST-T019(종료·권한), ST-T020(재요청),
 * ST-T045(차단 실패). MediaMTX Control API는 스텁 HTTP 서버다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@AppIntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class StreamingStopApiIntegrationTest {

    private static final String OK = "{\"status\":\"ok\"}";
    private static final String NOT_FOUND = "{\"status\":\"error\",\"error\":\"session not found\"}";

    private static final List<String> MEDIA_REQUESTS = new CopyOnWriteArrayList<>();
    private static final HttpServer MEDIA_SERVER = startMediaServer();
    private static volatile int mediaStatus;
    private static volatile String mediaBody;
    private static volatile Runnable duringMedia;

    @DynamicPropertySource
    static void mediaMtx(DynamicPropertyRegistry registry) {
        registry.add("streaming.mediamtx.api-base-url", () -> "http://127.0.0.1:" + MEDIA_SERVER.getAddress().getPort());
    }

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private BroadcastTransitionApi transitions;
    @Value("${streaming.publish.auth-secret}")
    private String authSecret;
    @Value("${streaming.publish.api-secret}")
    private String apiSecret;

    private String csrf;
    private long owner;

    @BeforeEach
    void setUp() throws Exception {
        MEDIA_REQUESTS.clear();
        media(200, OK);
        duringMedia = () -> { };
        csrf = RealCsrf.issue(mockMvc);
        owner = insertMember("owner01");
    }

    @AfterEach
    void cleanUp() {
        jdbc.execute("ALTER TABLE stream_sessions DROP CONSTRAINT IF EXISTS test_no_closed");
        jdbc.update("DELETE FROM stream_sessions");
        jdbc.update("DELETE FROM broadcast_stream_sessions");
        jdbc.update("DELETE FROM broadcasts");
        jdbc.update("DELETE FROM members");
    }

    @AfterAll
    static void stopMediaServer() {
        MEDIA_SERVER.stop(0);
    }

    // ---- 종료 (ST-T019) ----

    @Test
    void liveBroadcastIsEndedBeforeItsConnectionIsStopped(CapturedOutput output) throws Exception {
        long id = insertBroadcast("READY");
        Issued issued = issued(id, "start");
        String connection = UUID.randomUUID().toString();
        assertThat(authorize(id, issued.credential(), connection)).isEqualTo(204);
        assertThat(signal(id, "available", connection)).isEqualTo(204);
        assertThat(broadcastStatus(id)).isEqualTo("LIVE");
        List<String> atKick = new CopyOnWriteArrayList<>();
        duringMedia = () -> atKick.addAll(List.of(broadcastStatus(id), sessionStatus(issued.session())));

        assertStopped(id, true);

        assertThat(atKick).containsExactly("ENDED", "STOPPING"); // 다른 연결에서 보이므로 둘 다 커밋됐다
        assertThat(MEDIA_REQUESTS).containsExactly("POST /v3/webrtc/sessions/kick/" + connection);
        assertThat(sessionStatus(issued.session())).isEqualTo("CLOSED");

        // 연결이 끊겨 뒤늦게 온 신호는 방송을 바꾸지 않는다
        for (String late : new String[] {"unavailable", "available"}) {
            assertThat(signal(id, late, connection)).isEqualTo(204);
        }
        assertThat(broadcastStatus(id)).isEqualTo("ENDED");
        assertThat(authorize(id, issued.credential(), UUID.randomUUID().toString())).isEqualTo(403);
        assertThat(output.getAll()).doesNotContain(issued.credential()).doesNotContain(apiSecret)
                .doesNotContain(connection);
    }

    @Test
    void interruptedBroadcastIsEndedAndPreparingCredentialIsRevoked() throws Exception { // ST-T006
        long id = insertBroadcast("INTERRUPTED");
        Issued issued = issued(id, "reconnect");

        assertStopped(id, true);

        assertThat(sessionStatus(issued.session())).isEqualTo("CLOSED");
        assertThat(authorize(id, issued.credential(), UUID.randomUUID().toString())).isEqualTo(403);
        assertThat(MEDIA_REQUESTS).isEmpty();
    }

    @Test
    void inactiveOwnerCanStop() throws Exception { // BC-D060
        long id = insertBroadcast("LIVE");
        UUID session = insertSession(id, "ACTIVE");
        jdbc.update("UPDATE members SET account_status = 'DISABLED' WHERE id = ?", owner);

        assertStopped(id, true);

        assertThat(sessionStatus(session)).isEqualTo("CLOSED");
    }

    // ---- 거부 (ST-T019) ----

    @Test
    void unauthenticatedIs401() throws Exception {
        long id = insertBroadcast("LIVE");

        assertRefused(id, request(id, "stop").with(RealCsrf.token(csrf)), 401, "AUTH_UNAUTHENTICATED");
    }

    @Test
    void missingCsrfIs403() throws Exception {
        long id = insertBroadcast("LIVE");

        assertRefused(id, request(id, "stop").with(member(owner)), 403, "AUTH_CSRF_INVALID");
    }

    @ParameterizedTest
    @ValueSource(strings = {"LIVE", "ENDED"})
    void otherMemberIs403(String state) throws Exception {
        long id = insertBroadcast(state);
        long other = insertMember("other01");

        assertRefused(id, request(id, "stop").with(member(other)).with(RealCsrf.token(csrf)), 403,
                "AUTH_ACCESS_DENIED");
    }

    @Test
    void missingBroadcastIs404() throws Exception {
        mockMvc.perform(stop(Long.MAX_VALUE)).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("BROADCAST_NOT_FOUND"));
    }

    @Test
    void deletedBroadcastIs404() throws Exception {
        long id = insertBroadcast("ENDED");
        jdbc.update("UPDATE broadcasts SET deleted_at = now() WHERE id = ?", id);

        assertRefused(id, stop(id), 404, "BROADCAST_NOT_FOUND");
    }

    @Test
    void readyBroadcastIs409() throws Exception {
        long id = insertBroadcast("READY");

        assertRefused(id, stop(id), 409, "STREAM_NOT_STOPPABLE");
    }

    // ---- 차단 실패와 재요청 (ST-T020·ST-T045) ----

    @ParameterizedTest
    @CsvSource({"CONNECTING,CONNECTING", "ACTIVE,STOPPING"})
    void requestAgainStopsRemainingConnection(String before, String kept, CapturedOutput output) throws Exception {
        long id = insertBroadcast("LIVE");
        UUID session = insertSession(id, before);
        media(500, "{\"status\":\"error\",\"error\":\"boom\"}");

        assertStopped(id, false);
        assertThat(MEDIA_REQUESTS).hasSize(2); // 최초 1번 + 재시도 1번
        assertThat(sessionStatus(session)).isEqualTo(kept);
        assertThat(output.getAll()).contains("송출 연결 종료를 확인하지 못함")
                .doesNotContain(connectionOf(session)).doesNotContain(apiSecret);

        MEDIA_REQUESTS.clear();
        media(404, NOT_FOUND);
        assertStopped(id, true);
        assertThat(MEDIA_REQUESTS).containsExactly("POST /v3/webrtc/sessions/kick/" + connectionOf(session));
        assertThat(sessionStatus(session)).isEqualTo("CLOSED");
    }

    /** 연결은 끊겼는데 세션 정리(CLOSED 저장)가 실패하면, 재요청이 MediaMTX의 세션 없음 404를 확인하고 정리를 마친다. */
    @Test
    void requestAgainClosesSessionWhoseClosingFailed(CapturedOutput output) throws Exception {
        long id = insertBroadcast("LIVE");
        UUID session = insertSession(id, "ACTIVE");
        duringMedia = () -> jdbc.execute(
                "ALTER TABLE stream_sessions ADD CONSTRAINT test_no_closed CHECK (status <> 'CLOSED')");

        assertStopped(id, false);
        assertThat(MEDIA_REQUESTS).hasSize(1);
        assertThat(sessionStatus(session)).isEqualTo("STOPPING");
        assertThat(output.getAll()).contains("종료 뒤 미디어 차단 실패").doesNotContain(connectionOf(session));

        jdbc.execute("ALTER TABLE stream_sessions DROP CONSTRAINT test_no_closed");
        duringMedia = () -> { };
        media(404, NOT_FOUND);
        assertStopped(id, true);
        assertThat(sessionStatus(session)).isEqualTo("CLOSED");
    }

    @Test
    void otherNotFoundIsNotConfirmation() throws Exception {
        long id = insertBroadcast("LIVE");
        insertSession(id, "ACTIVE");
        media(404, "{\"status\":\"error\",\"error\":\"path not found\"}");

        assertStopped(id, false);
        assertThat(MEDIA_REQUESTS).hasSize(1);
    }

    @Test
    void connectionOfSessionFailedBySignalIsStillKicked() throws Exception {
        long id = insertBroadcast("INTERRUPTED");
        UUID session = insertSession(id, "CONNECTING");
        media(500, "{}");
        assertStopped(id, false);
        // 방송이 끝난 뒤의 시작 신호는 송출 확인이 거부돼 세션이 FAILED가 된다(연결은 남는다)
        assertThat(signal(id, "available", connectionOf(session))).isEqualTo(204);
        assertThat(sessionStatus(session)).isEqualTo("FAILED");

        MEDIA_REQUESTS.clear();
        media(200, OK);
        assertStopped(id, true);

        assertThat(MEDIA_REQUESTS).containsExactly("POST /v3/webrtc/sessions/kick/" + connectionOf(session));
        assertThat(sessionStatus(session)).isEqualTo("FAILED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"start", "reconnect"})
    void endedBroadcastCannotPublishAgain(String action) throws Exception {
        long id = insertBroadcast("INTERRUPTED");
        Issued issued = issued(id, "reconnect");
        assertThat(transitions.end(id, owner)).isEqualTo(BroadcastTransitionResult.CHANGED); // 종료 API를 거치지 않은 ENDED

        assertThat(authorize(id, issued.credential(), UUID.randomUUID().toString())).isEqualTo(403);
        mockMvc.perform(request(id, action).with(member(owner)).with(RealCsrf.token(csrf)))
                .andExpect(status().isConflict());
    }

    // ---- 지원 ----

    private record Issued(UUID session, String credential) {
    }

    private Issued issued(long id, String action) throws Exception {
        String body = mockMvc.perform(request(id, action).with(member(owner)).with(RealCsrf.token(csrf)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return new Issued(UUID.fromString(JsonPath.read(body, "$.streamSessionId")),
                JsonPath.read(body, "$.publishCredential"));
    }

    private static MockHttpServletRequestBuilder request(long id, String action) {
        return post("/api/v1/broadcasts/" + id + "/" + action);
    }

    private MockHttpServletRequestBuilder stop(long id) {
        return request(id, "stop").with(member(owner)).with(RealCsrf.token(csrf));
    }

    private void assertStopped(long id, boolean mediaStopped) throws Exception {
        mockMvc.perform(stop(id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$.broadcastId").value(id))
                .andExpect(jsonPath("$.status").value("ENDED"))
                .andExpect(jsonPath("$.mediaStopped").value(mediaStopped));
        assertThat(broadcastStatus(id)).isEqualTo("ENDED");
    }

    /** 거부되고 방송·송출 세션·연결을 바꾸지 않는다. */
    private void assertRefused(long id, MockHttpServletRequestBuilder request, int code, String errorCode)
            throws Exception {
        UUID session = insertSession(id, "ACTIVE");
        String before = broadcastStatus(id);

        mockMvc.perform(request).andExpect(status().is(code)).andExpect(jsonPath("$.code").value(errorCode));

        assertThat(broadcastStatus(id)).isEqualTo(before);
        assertThat(sessionStatus(session)).isEqualTo("ACTIVE");
        assertThat(MEDIA_REQUESTS).isEmpty();
    }

    private static void media(int status, String body) {
        mediaStatus = status;
        mediaBody = body;
    }

    private int authorize(long id, String credential, String connection) throws Exception {
        return mockMvc.perform(post("/internal/streaming/mediamtx/auth").header("Authorization", mediaMtxBasic())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ip\":\"192.168.0.20\",\"user\":\"\",\"password\":\"\",\"token\":\"" + credential
                                + "\",\"action\":\"publish\",\"path\":\"live/" + pathOf(id)
                                + "\",\"protocol\":\"webrtc\",\"id\":\"" + connection + "\",\"query\":\"\"}"))
                .andReturn().getResponse().getStatus();
    }

    private int signal(long id, String event, String connection) throws Exception {
        return mockMvc.perform(post("/internal/streaming/mediamtx/signals").header("Authorization", mediaMtxBasic())
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .content("event=" + event + "&sourceType=webRTCSession&sourceId=" + connection
                                + "&path=live/" + pathOf(id)))
                .andReturn().getResponse().getStatus();
    }

    private String mediaMtxBasic() {
        return "Basic " + Base64.getEncoder()
                .encodeToString(("mediamtx:" + authSecret).getBytes(StandardCharsets.UTF_8));
    }

    private long insertMember(String username) {
        return jdbc.queryForObject("INSERT INTO members (username, password_hash, email, email_verified, nickname, role, "
                + "account_type, account_status, created_at, updated_at) VALUES (?, 'x', ?, true, ?, 'USER', 'LOCAL', "
                + "'ACTIVE', now(), now()) RETURNING id", Long.class, username, username + "@example.com", username);
    }

    private long insertBroadcast(String state) {
        long id = jdbc.queryForObject("INSERT INTO broadcasts (owner_id, title, stream_path_id, status, version, "
                + "created_at, updated_at) VALUES (?, '제목', ?, 'READY', 0, now(), now()) RETURNING id", Long.class,
                owner, hex32());
        if (!state.equals("READY")) {
            // now()는 DB 시계, 전이 시각은 JVM 시계라 역전될 수 있어 시작·중단을 과거로 둔다(마감 = 중단 + 180초)
            jdbc.update("UPDATE broadcasts SET status = ?, active_stream_session_id = ?, "
                    + "started_at = now() - interval '2 minutes', "
                    + "interrupted_at = CASE WHEN ? = 'INTERRUPTED' THEN now() - interval '1 minute' END, "
                    + "reconnect_deadline_at = CASE WHEN ? = 'INTERRUPTED' THEN now() + interval '2 minutes' END, "
                    + "ended_at = CASE WHEN ? = 'ENDED' THEN now() END WHERE id = ?",
                    state, UUID.randomUUID(), state, state, state, id);
        }
        return id;
    }

    /** 연결 식별자가 있는 유효 세션. */
    private UUID insertSession(long id, String state) {
        UUID session = UUID.randomUUID();
        jdbc.update("INSERT INTO stream_sessions (id, broadcast_id, publisher_id, status, connection_id, credential_hash, "
                + "credential_expires_at, started_at, version, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, "
                + "now() + interval '5 minutes', CASE WHEN ? <> 'CONNECTING' THEN now() - interval '1 minute' END, 1, "
                + "now() - interval '2 minutes', now())",
                session, id, owner, state, UUID.randomUUID().toString(), hex32() + hex32(), state);
        return session;
    }

    private static String hex32() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    private String pathOf(long id) {
        return jdbc.queryForObject("SELECT stream_path_id FROM broadcasts WHERE id = ?", String.class, id);
    }

    private String broadcastStatus(long id) {
        return jdbc.queryForObject("SELECT status FROM broadcasts WHERE id = ?", String.class, id);
    }

    private String sessionStatus(UUID id) {
        return jdbc.queryForObject("SELECT status FROM stream_sessions WHERE id = ?", String.class, id);
    }

    private String connectionOf(UUID id) {
        return jdbc.queryForObject("SELECT connection_id FROM stream_sessions WHERE id = ?", String.class, id);
    }

    private static HttpServer startMediaServer() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                try {
                    MEDIA_REQUESTS.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath());
                    duringMedia.run();
                    byte[] bytes = mediaBody.getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
                    exchange.sendResponseHeaders(mediaStatus, bytes.length);
                    try (OutputStream out = exchange.getResponseBody()) {
                        out.write(bytes);
                    }
                } finally {
                    exchange.close();
                }
            });
            server.start();
            return server;
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}
