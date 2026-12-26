package com.yhs.livestreaming.streaming;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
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
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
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
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import testsupport.AppIntegrationTest;
import testsupport.RealCsrf;

/**
 * 재연결 API를 실제 보안 체인·broadcast·PostgreSQL로 확인한다. ST-T016(LIVE 복구), ST-T017(마감 3단계), ST-T018(권한·상태·옛 신호),
 * ST-T043(옛 세션 대체), ST-T044(동시·순차). MediaMTX Control API는 스텁 HTTP 서버다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@AppIntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class StreamingReconnectApiIntegrationTest {

    private static final ExecutorService MEDIA_THREADS = Executors.newFixedThreadPool(4);
    private static final HttpServer MEDIA_SERVER = startMediaServer();
    private static volatile int mediaStatus;
    private static volatile String mediaBody;
    /** 동시 요청이 모두 같은 옛 세션을 확인한 뒤 진행하게 한다. null이면 바로 답한다. */
    private static volatile CyclicBarrier mediaBarrier;

    @DynamicPropertySource
    static void mediaMtx(DynamicPropertyRegistry registry) {
        registry.add("streaming.mediamtx.api-base-url", () -> "http://127.0.0.1:" + MEDIA_SERVER.getAddress().getPort());
    }

    /** 평소에는 시스템 시각이고, 마감 경계 테스트만 고정한다. */
    @TestBean(name = "clock")
    private Clock clock;

    private static final SettableClock CLOCK = new SettableClock();

    static Clock clock() {
        return CLOCK;
    }

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private BroadcastTransitionApi transitions;
    @Value("${streaming.publish.auth-secret}")
    private String authSecret;

    private String csrf;
    private long owner;

    @BeforeEach
    void setUp() throws Exception {
        mediaStatus = 404;
        mediaBody = "{\"status\":\"error\",\"error\":\"session not found\"}";
        csrf = RealCsrf.issue(mockMvc);
        owner = insertMember("owner01");
    }

    @AfterEach
    void cleanUp() {
        mediaBarrier = null;
        CLOCK.fixed = null;
        jdbc.update("DELETE FROM stream_sessions");
        jdbc.update("DELETE FROM broadcast_stream_sessions");
        jdbc.update("DELETE FROM broadcasts");
        jdbc.update("DELETE FROM members");
    }

    @AfterAll
    static void stopMediaServer() {
        MEDIA_SERVER.stop(0);
        MEDIA_THREADS.shutdownNow();
    }

    // ---- 복구 흐름 (ST-T016) ----

    @Test
    void interruptedBroadcastGoesLiveAgainOnlyAfterNewPublishIsConfirmed(CapturedOutput output) throws Exception {
        long id = insertBroadcast("READY");
        Issued started = issued(id, "start");
        String first = UUID.randomUUID().toString();
        assertThat(authorize(id, started.credential(), first)).isEqualTo(204);
        assertThat(signal(id, "available", first)).isEqualTo(204);
        assertThat(broadcastStatus(id)).isEqualTo("LIVE");
        assertThat(signal(id, "unavailable", first)).isEqualTo(204);
        assertThat(broadcastStatus(id)).isEqualTo("INTERRUPTED");

        String body = mockMvc.perform(reconnect(id))
                .andExpect(status().isCreated())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.broadcastId").value(id))
                .andExpect(jsonPath("$.publishUrl").value("https://localhost:8443/live/" + pathOf(id) + "/whip"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String credential = JsonPath.read(body, "$.publishCredential");
        UUID reconnected = UUID.fromString(JsonPath.read(body, "$.streamSessionId"));
        assertThat(reconnected).isNotEqualTo(started.session());
        assertThat(broadcastStatus(id)).isEqualTo("INTERRUPTED");

        String second = UUID.randomUUID().toString();
        assertThat(authorize(id, credential, second)).isEqualTo(204);
        assertThat(broadcastStatus(id)).isEqualTo("INTERRUPTED");
        assertThat(signal(id, "available", second)).isEqualTo(204);
        assertThat(broadcastStatus(id)).isEqualTo("LIVE");
        assertThat(jdbc.queryForObject("SELECT active_stream_session_id FROM broadcasts WHERE id = ?", UUID.class, id))
                .isEqualTo(reconnected);

        // 늦게 온 옛 세션의 신호는 다시 LIVE가 된 방송을 바꾸지 않는다(ST-T018)
        assertThat(signal(id, "unavailable", first)).isEqualTo(204);
        assertThat(signal(id, "available", first)).isEqualTo(204);
        assertThat(broadcastStatus(id)).isEqualTo("LIVE");
        assertThat(sessionStatus(reconnected)).isEqualTo("ACTIVE");

        // 이미 쓴 세션으로는 재연결되지 않는다(ST-T018, BC-D059)
        assertThat(signal(id, "unavailable", second)).isEqualTo(204);
        for (UUID used : new UUID[] {started.session(), reconnected}) {
            assertThat(transitions.confirmPublish(id, owner, used)).isEqualTo(BroadcastTransitionResult.REJECTED);
        }
        assertThat(broadcastStatus(id)).isEqualTo("INTERRUPTED");
        assertThat(output.getAll()).doesNotContain(credential);
    }

    // ---- 권한·상태 거부 (ST-T018) ----

    @Test
    void unauthenticatedIs401() throws Exception {
        long id = insertBroadcast("INTERRUPTED");

        assertRefused(request(id, "reconnect").with(RealCsrf.token(csrf)), 401, "AUTH_UNAUTHENTICATED");
    }

    @Test
    void missingCsrfIs403() throws Exception {
        long id = insertBroadcast("INTERRUPTED");

        assertRefused(request(id, "reconnect").with(member(owner)), 403, "AUTH_CSRF_INVALID");
    }

    @Test
    void otherMemberIs403() throws Exception {
        long id = insertBroadcast("INTERRUPTED");
        long other = insertMember("other01");

        assertRefused(request(id, "reconnect").with(member(other)).with(RealCsrf.token(csrf)), 403,
                "AUTH_ACCESS_DENIED");
    }

    @Test
    void inactiveOwnerIs403() throws Exception {
        long id = insertBroadcast("INTERRUPTED");
        jdbc.update("UPDATE members SET account_status = 'DISABLED' WHERE id = ?", owner);

        assertRefused(reconnect(id), 403, "AUTH_ACCESS_DENIED");
    }

    @Test
    void missingBroadcastIs404() throws Exception {
        assertRefused(reconnect(Long.MAX_VALUE), 404, "BROADCAST_NOT_FOUND");
    }

    @ParameterizedTest
    @ValueSource(strings = {"READY", "LIVE", "ENDED"})
    void notInterruptedBroadcastIs409(String state) throws Exception {
        assertRefused(reconnect(insertBroadcast(state)), 409, "STREAM_NOT_RECONNECTABLE");
    }

    // ---- 마감 경계: now < reconnectDeadlineAt (ST-T017, BC-D010) ----

    @ParameterizedTest
    @CsvSource({"-1,true", "0,false", "1,false"})
    void deadlineIsCheckedWhenIssuing(long microsAfterDeadline, boolean allowed) throws Exception {
        long id = insertBroadcast("INTERRUPTED");

        CLOCK.fixed = deadlineOf(id).plus(microsAfterDeadline, ChronoUnit.MICROS);

        if (allowed) {
            mockMvc.perform(reconnect(id)).andExpect(status().isCreated());
        } else {
            assertRefused(reconnect(id), 409, "STREAM_RECONNECT_EXPIRED");
        }
    }

    @ParameterizedTest
    @CsvSource({"-1,204,CONNECTING", "0,403,PREPARING", "1,403,PREPARING"})
    void deadlineIsCheckedWhenPublishIsAuthorized(long microsAfterDeadline, int code, String sessionState)
            throws Exception {
        long id = insertBroadcast("INTERRUPTED");
        Instant deadline = deadlineOf(id);
        CLOCK.fixed = deadline.minusSeconds(10);
        Issued issued = issued(id, "reconnect");

        CLOCK.fixed = deadline.plus(microsAfterDeadline, ChronoUnit.MICROS);

        assertThat(authorize(id, issued.credential(), UUID.randomUUID().toString())).isEqualTo(code);
        assertThat(sessionStatus(issued.session())).isEqualTo(sessionState);
    }

    @ParameterizedTest
    @CsvSource({"-1,LIVE,ACTIVE", "0,INTERRUPTED,FAILED", "1,INTERRUPTED,FAILED"})
    void deadlineIsCheckedWhenPublishIsConfirmed(long microsAfterDeadline, String broadcastState, String sessionState)
            throws Exception {
        long id = insertBroadcast("INTERRUPTED");
        Instant deadline = deadlineOf(id);
        CLOCK.fixed = deadline.minusSeconds(10);
        Issued issued = issued(id, "reconnect");
        String connection = UUID.randomUUID().toString();
        assertThat(authorize(id, issued.credential(), connection)).isEqualTo(204);

        CLOCK.fixed = deadline.plus(microsAfterDeadline, ChronoUnit.MICROS);

        assertThat(signal(id, "available", connection)).isEqualTo(204);
        assertThat(broadcastStatus(id)).isEqualTo(broadcastState);
        assertThat(sessionStatus(issued.session())).isEqualTo(sessionState);
    }

    // ---- 옛 세션 대체 (ST-T043) ----

    @ParameterizedTest
    @CsvSource({"CONNECTING,FAILED", "ACTIVE,CLOSED"})
    void oldSessionAbsentOnMediaServerIsReplaced(String oldState, String ended) throws Exception {
        long id = insertBroadcast("INTERRUPTED");
        UUID old = insertSession(id, oldState);

        Issued issued = issued(id, "reconnect");

        assertThat(sessionStatus(old)).isEqualTo(ended);
        assertThat(sessionStatus(issued.session())).isEqualTo("PREPARING");
    }

    @ParameterizedTest
    @CsvSource({"CONNECTING,200", "CONNECTING,401", "ACTIVE,200", "ACTIVE,401"})
    void oldSessionStillPublishingOrUnknownIsInUse(String oldState, int code) throws Exception {
        long id = insertBroadcast("INTERRUPTED");
        UUID old = insertSession(id, oldState);
        mediaStatus = code;
        mediaBody = "{\"id\":\"" + connectionOf(old) + "\",\"state\":\"publish\",\"peerConnectionEstablished\":true}";

        assertInUse(id);

        assertThat(sessionStatus(old)).isEqualTo(oldState);
        assertThat(validSessions(id)).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"CONNECTING", "ACTIVE"})
    void mediaServerOutageIs503AndKeepsOldSession(String oldState) throws Exception { // ST-T023, ST-D043
        long id = insertBroadcast("INTERRUPTED");
        UUID old = insertSession(id, oldState);
        mediaStatus = 500;

        mockMvc.perform(reconnect(id)).andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Content-Type", "application/problem+json"))
                .andExpect(jsonPath("$.code").value("MEDIA_SERVER_UNAVAILABLE"));

        assertThat(sessionStatus(old)).isEqualTo(oldState);
        assertThat(validSessions(id)).isEqualTo(1);
    }

    @Test
    void mediaServerOutageOnStartIs503OnlyWhenItMustBeAsked() throws Exception { // ST-T023, ST-D043
        mediaStatus = 503;
        long fresh = insertBroadcast("READY");
        mockMvc.perform(request(fresh, "start").with(member(owner)).with(RealCsrf.token(csrf)))
                .andExpect(status().isCreated());

        long id = insertBroadcast("READY");
        UUID old = insertSession(id, "CONNECTING");
        jdbc.update("UPDATE stream_sessions SET credential_expires_at = now() - interval '1 second' WHERE id = ?", old);
        mockMvc.perform(request(id, "start").with(member(owner)).with(RealCsrf.token(csrf)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("MEDIA_SERVER_UNAVAILABLE"));
        assertThat(sessionStatus(old)).isEqualTo("CONNECTING");
    }

    @Test
    void stoppingSessionIsNotReplaced() throws Exception {
        long id = insertBroadcast("INTERRUPTED");
        UUID old = insertSession(id, "STOPPING");

        assertInUse(id);

        assertThat(sessionStatus(old)).isEqualTo("STOPPING");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void sessionReplacedByReconnectCannotAffectNewLive(boolean oldWasLive) throws Exception { // ST-T018·ST-T044
        long id = insertBroadcast(oldWasLive ? "READY" : "INTERRUPTED");
        Issued old = issued(id, oldWasLive ? "start" : "reconnect");
        String oldConnection = UUID.randomUUID().toString();
        assertThat(authorize(id, old.credential(), oldConnection)).isEqualTo(204);
        if (oldWasLive) {
            assertThat(signal(id, "available", oldConnection)).isEqualTo(204);
            // 끊김 신호를 잃어 방송만 INTERRUPTED가 됐다
            assertThat(transitions.interrupt(id, old.session())).isEqualTo(BroadcastTransitionResult.CHANGED);
        }
        assertThat(sessionStatus(old.session())).isEqualTo(oldWasLive ? "ACTIVE" : "CONNECTING");

        Issued next = issued(id, "reconnect");
        assertThat(sessionStatus(old.session())).isEqualTo(oldWasLive ? "CLOSED" : "FAILED");
        assertThat(authorize(id, old.credential(), UUID.randomUUID().toString())).isEqualTo(403);
        String connection = UUID.randomUUID().toString();
        assertThat(authorize(id, next.credential(), connection)).isEqualTo(204);
        assertThat(signal(id, "available", connection)).isEqualTo(204);
        assertThat(broadcastStatus(id)).isEqualTo("LIVE");

        for (String late : new String[] {"unavailable", "available"}) {
            assertThat(signal(id, late, oldConnection)).isEqualTo(204);
        }
        assertThat(broadcastStatus(id)).isEqualTo("LIVE");
        assertThat(sessionStatus(next.session())).isEqualTo("ACTIVE");
    }

    // ---- 동시·순차 (ST-T044) ----

    @ParameterizedTest
    @ValueSource(strings = {"CONNECTING", "ACTIVE"})
    void concurrentReconnectsReplacingSameSessionLetOnlyOneSucceed(String oldState) throws Exception {
        long id = insertBroadcast("INTERRUPTED");
        insertSession(id, oldState);
        mediaBarrier = new CyclicBarrier(2);

        List<CompletableFuture<MockHttpServletResponse>> requests = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            requests.add(CompletableFuture.supplyAsync(() -> {
                try {
                    return mockMvc.perform(reconnect(id)).andReturn().getResponse();
                } catch (Exception ex) {
                    throw new IllegalStateException(ex);
                }
            }));
        }
        List<MockHttpServletResponse> responses = new ArrayList<>();
        for (CompletableFuture<MockHttpServletResponse> request : requests) {
            responses.add(request.get(20, TimeUnit.SECONDS));
        }

        assertThat(responses).extracting(MockHttpServletResponse::getStatus).containsExactlyInAnyOrder(201, 409);
        for (MockHttpServletResponse response : responses) {
            String body = response.getContentAsString(StandardCharsets.UTF_8);
            if (response.getStatus() == 409) {
                assertThat((String) JsonPath.read(body, "$.code")).isEqualTo("STREAM_SESSION_CONFLICT");
            } else {
                assertThat(authorize(id, JsonPath.read(body, "$.publishCredential"), UUID.randomUUID().toString()))
                        .isEqualTo(204);
            }
        }
        assertThat(validSessions(id)).isEqualTo(1);
    }

    @Test
    void nextReconnectReplacesPreparingAndItsCredentialIsRefused() throws Exception {
        long id = insertBroadcast("INTERRUPTED");
        Issued first = issued(id, "reconnect");
        Issued second = issued(id, "reconnect");

        assertThat(sessionStatus(first.session())).isEqualTo("CLOSED");
        assertThat(validSessions(id)).isEqualTo(1);
        assertThat(authorize(id, first.credential(), UUID.randomUUID().toString())).isEqualTo(403);
        assertThat(authorize(id, second.credential(), UUID.randomUUID().toString())).isEqualTo(204);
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

    private MockHttpServletRequestBuilder reconnect(long id) {
        return request(id, "reconnect").with(member(owner)).with(RealCsrf.token(csrf));
    }

    /** 거부되고 송출 세션·자격증명을 만들지 않는다. */
    private void assertRefused(MockHttpServletRequestBuilder request, int code, String errorCode) throws Exception {
        mockMvc.perform(request).andExpect(status().is(code)).andExpect(jsonPath("$.code").value(errorCode));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM stream_sessions", Long.class)).isZero();
    }

    private void assertInUse(long id) throws Exception {
        mockMvc.perform(reconnect(id)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STREAM_SESSION_IN_USE"));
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
                owner, UUID.randomUUID().toString().replace("-", ""));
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

    /** 자격증명이 만료되지 않은 옛 세션. */
    private UUID insertSession(long id, String state) {
        UUID session = UUID.randomUUID();
        jdbc.update("INSERT INTO stream_sessions (id, broadcast_id, publisher_id, status, connection_id, credential_hash, "
                + "credential_expires_at, started_at, version, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, "
                + "now() + interval '5 minutes', CASE WHEN ? <> 'CONNECTING' THEN now() - interval '1 minute' END, 1, "
                + "now() - interval '2 minutes', now())",
                session, id, owner, state, UUID.randomUUID().toString(), "c".repeat(64), state);
        return session;
    }

    private Instant deadlineOf(long id) {
        return jdbc.queryForObject("SELECT reconnect_deadline_at FROM broadcasts WHERE id = ?", Timestamp.class, id)
                .toInstant();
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

    private long validSessions(long id) {
        return jdbc.queryForObject("SELECT count(*) FROM stream_sessions WHERE broadcast_id = ? AND status IN "
                + "('PREPARING', 'CONNECTING', 'ACTIVE', 'STOPPING')", Long.class, id);
    }

    private static HttpServer startMediaServer() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setExecutor(MEDIA_THREADS);
            server.createContext("/", exchange -> {
                try {
                    CyclicBarrier barrier = mediaBarrier;
                    if (barrier != null) {
                        barrier.await(1500, TimeUnit.MILLISECONDS); // Client read timeout(2초)보다 짧게
                    }
                    byte[] bytes = mediaBody.getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
                    exchange.sendResponseHeaders(mediaStatus, bytes.length);
                    try (OutputStream out = exchange.getResponseBody()) {
                        out.write(bytes);
                    }
                } catch (IOException ex) {
                    throw ex;
                } catch (Exception ex) {
                    throw new IOException(ex);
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

    private static final class SettableClock extends Clock {
        private volatile Instant fixed;

        @Override
        public Instant instant() {
            Instant value = fixed;
            return value != null ? value : Instant.now();
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }
}
