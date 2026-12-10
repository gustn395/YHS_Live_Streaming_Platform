package com.yhs.livestreaming.streaming;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import com.yhs.livestreaming.broadcast.app.BroadcastReconciliationService;
import com.yhs.livestreaming.broadcast.app.ReconciliationRun;
import com.yhs.livestreaming.broadcast.app.api.BroadcastTransitionApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastTransitionResult;
import com.yhs.livestreaming.streaming.app.StreamSessionRepository;
import com.yhs.livestreaming.streaming.domain.StreamSession;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import testsupport.AppIntegrationTest;

/**
 * ST-T025 (4): broadcast 기동 LIVE 대사가 Streaming 실제 구현체(StreamActivityLookup → MediaMtxSessionClient)로 동작한다. MediaMTX는
 * 스텁 HTTP 서버로 대신한다. 판정 조합 전체는 streaming 모듈 단위 테스트가 맡고, 여기서는 연결만 확인한다(ST-D015·ST-D017).
 * 스텁은 실제 MediaMTX처럼 Control API 비밀(Basic {@code yhs-backend})이 없거나 틀리면 401을 준다(ST-D019 (2), ST-T039).
 */
@SpringBootTest
@AppIntegrationTest
class StreamingReconciliationIntegrationTest {

    private static final String STUB_API_SECRET = "stub-control-api-secret-0123456789abcdef";
    private static final String EXPECTED_AUTHORIZATION = "Basic " + Base64.getEncoder()
            .encodeToString(("yhs-backend:" + STUB_API_SECRET).getBytes(StandardCharsets.UTF_8));
    private static final HttpServer MEDIA_SERVER = startMediaServer();
    private static final List<String> REQUESTED = new CopyOnWriteArrayList<>();
    private static volatile int responseStatus = 500;
    private static volatile String responseBody = "{\"status\":\"error\",\"error\":\"not configured\"}";

    @DynamicPropertySource
    static void mediaMtx(DynamicPropertyRegistry registry) {
        registry.add("streaming.mediamtx.api-base-url", () -> "http://127.0.0.1:" + MEDIA_SERVER.getAddress().getPort());
        registry.add("streaming.publish.api-secret", () -> STUB_API_SECRET);
    }

    @Autowired
    private BroadcastReconciliationService reconciliation;
    @Autowired
    private BroadcastTransitionApi transitions;
    @Autowired
    private StreamSessionRepository sessions;
    @Autowired
    private JdbcTemplate jdbc;

    private long owner;
    private long broadcastId;
    private UUID connectionId;

    @BeforeEach
    void setUp() {
        REQUESTED.clear();
        owner = jdbc.queryForObject("INSERT INTO members (username, password_hash, email, email_verified, nickname, role, "
                + "account_type, account_status, created_at, updated_at) VALUES ('owner01', 'x', 'owner@example.com', "
                + "true, '방송자', 'USER', 'LOCAL', 'ACTIVE', now(), now()) RETURNING id", Long.class);
        broadcastId = jdbc.queryForObject("INSERT INTO broadcasts (owner_id, title, stream_path_id, status, version, "
                + "created_at, updated_at) VALUES (?, '원본', ?, 'READY', 0, now(), now()) RETURNING id", Long.class,
                owner, UUID.randomUUID().toString().replace("-", ""));
        UUID sessionId = UUID.randomUUID();
        connectionId = UUID.randomUUID();
        StreamSession session = StreamSession.prepare(sessionId, broadcastId, owner, "b".repeat(64),
                Instant.now().plusSeconds(300));
        session.markConnecting(connectionId.toString());
        session.markActive(Instant.now());
        sessions.saveAndFlush(session);
        assertThat(transitions.confirmPublish(broadcastId, owner, sessionId)).isEqualTo(BroadcastTransitionResult.CHANGED);
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM stream_sessions");
        jdbc.update("DELETE FROM broadcast_stream_sessions");
        jdbc.update("DELETE FROM broadcasts");
        jdbc.update("DELETE FROM members");
    }

    @AfterAll
    static void stopMediaServer() {
        MEDIA_SERVER.stop(0);
    }

    @Test
    void publishingSessionKeepsLiveBroadcast() {
        respond(200, "{\"id\":\"" + connectionId + "\",\"state\":\"publish\",\"peerConnectionEstablished\":true,"
                + "\"path\":\"live/0123456789abcdef0123456789abcdef\",\"inboundBytes\":100}");
        ReconciliationRun run = reconciliation.start().orElseThrow();

        run.step();

        assertThat(status()).isEqualTo("LIVE");
        assertThat(REQUESTED).containsExactly("/v3/webrtc/sessions/get/" + connectionId);
        assertThat(run.isFinished()).isTrue(); // 활성은 완료(BC-D063 (4))
    }

    @Test
    void sessionAbsentInMediaMtxInterruptsLiveBroadcast() {
        respond(404, "{\"status\":\"error\",\"error\":\"session not found\"}");
        ReconciliationRun run = reconciliation.start().orElseThrow();

        run.step();

        assertThat(status()).isEqualTo("INTERRUPTED");
        assertThat(REQUESTED).containsExactly("/v3/webrtc/sessions/get/" + connectionId);
        assertThat(run.isFinished()).isTrue();
    }

    @Test
    void mediaMtxErrorKeepsLiveBroadcast() {
        respond(500, "{\"status\":\"error\",\"error\":\"boom\"}");
        ReconciliationRun run = reconciliation.start().orElseThrow();

        run.step();

        assertThat(status()).isEqualTo("LIVE");
        assertThat(REQUESTED).containsExactly("/v3/webrtc/sessions/get/" + connectionId);
        assertThat(run.isFinished()).isFalse(); // 조회 불가는 끝나지 않은 대상으로 남는다(BC-D065)
    }

    private String status() {
        return jdbc.queryForObject("SELECT status FROM broadcasts WHERE id = ?", String.class, broadcastId);
    }

    private static void respond(int status, String body) {
        responseStatus = status;
        responseBody = body;
    }

    private static HttpServer startMediaServer() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                try {
                    REQUESTED.add(exchange.getRequestURI().getPath());
                    boolean authorized = EXPECTED_AUTHORIZATION.equals(
                            exchange.getRequestHeaders().getFirst("Authorization"));
                    String body = authorized ? responseBody : "{\"status\":\"error\",\"error\":\"authentication error\"}";
                    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
                    exchange.sendResponseHeaders(authorized ? responseStatus : 401, bytes.length);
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
