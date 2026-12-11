package com.yhs.livestreaming.streaming.out;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import com.yhs.livestreaming.streaming.app.MediaKickResult;
import com.yhs.livestreaming.streaming.app.PublishSessionState;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import com.yhs.livestreaming.streaming.app.PublishProperties;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * ST-T025 (2)·ST-T023 ST-W08 몫: Control API 세션 조회 응답의 판정(ST-D015 (2))과 Timeout·통신 실패(ST-D016). 응답 모양은 MediaMTX
 * v1.21.4 실측(2026-12-07): 세션 없음은 JSON 404 {@code session not found}, 잘못된 경로는 text/plain 404다.
 */
@ExtendWith(OutputCaptureExtension.class)
class MediaMtxSessionClientTest {

    private static final UUID CONNECTION_ID = UUID.fromString("6b1f2a3c-4d5e-4f60-8a7b-9c0d1e2f3a4b");

    private HttpServer server;
    private final AtomicReference<String> requestedPath = new AtomicReference<>();
    private final AtomicReference<String> requestedMethod = new AtomicReference<>();
    private final AtomicReference<String> authorization = new AtomicReference<>();
    private static final String API_SECRET = "api-secret-0123456789abcdefghijklm";
    private static final PublishProperties PUBLISH = new PublishProperties("auth-secret-0123456789abcdefghijk",
            API_SECRET, null, null, null);
    private volatile Responder responder;

    @FunctionalInterface
    private interface Responder {
        void respond(com.sun.net.httpserver.HttpExchange exchange) throws IOException;
    }

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requestedPath.set(exchange.getRequestURI().getPath());
            requestedMethod.set(exchange.getRequestMethod());
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            try {
                responder.respond(exchange);
            } finally {
                exchange.close();
            }
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void establishedPublishSessionWithSameIdIsPublishing() {
        respondJson(200, sessionJson(CONNECTION_ID.toString(), "publish", true));

        assertThat(client(Duration.ofSeconds(2)).findPublishSession(CONNECTION_ID)).isEqualTo(PublishSessionState.PUBLISHING);
        assertThat(requestedPath.get()).isEqualTo("/v3/webrtc/sessions/get/" + CONNECTION_ID);
    }

    @Test
    void sendsControlApiSecretAsBasicAuthorization() { // ST-T039, ST-D019 (2)
        respondJson(200, sessionJson(CONNECTION_ID.toString(), "publish", true));

        client(Duration.ofSeconds(2)).findPublishSession(CONNECTION_ID);

        String expected = "Basic " + java.util.Base64.getEncoder().encodeToString(
                (PublishProperties.CONTROL_API_USER + ":" + API_SECRET).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertThat(authorization.get()).isEqualTo(expected);
    }

    @Test
    void unauthorizedControlApiResponseIsUnknown() { // 비밀 불일치(MediaMTX 401)는 판정 불가
        respondJson(401, "{\"status\":\"error\",\"error\":\"authentication error\"}");

        assertThat(client(Duration.ofSeconds(2)).findPublishSession(CONNECTION_ID)).isEqualTo(PublishSessionState.UNKNOWN);
    }

    @Test
    void publishSessionNotYetEstablishedIsUnknown() {
        respondJson(200, sessionJson(CONNECTION_ID.toString(), "publish", false));

        assertThat(client(Duration.ofSeconds(2)).findPublishSession(CONNECTION_ID)).isEqualTo(PublishSessionState.UNKNOWN);
    }

    @Test
    void readSessionIsUnknown() {
        respondJson(200, sessionJson(CONNECTION_ID.toString(), "read", true));

        assertThat(client(Duration.ofSeconds(2)).findPublishSession(CONNECTION_ID)).isEqualTo(PublishSessionState.UNKNOWN);
    }

    @Test
    void differentIdIsUnknown() {
        respondJson(200, sessionJson(UUID.randomUUID().toString(), "publish", true));

        assertThat(client(Duration.ofSeconds(2)).findPublishSession(CONNECTION_ID)).isEqualTo(PublishSessionState.UNKNOWN);
    }

    @Test
    void missingRequiredFieldIsUnknown() {
        respondJson(200, "{\"id\":\"" + CONNECTION_ID + "\",\"state\":\"publish\"}");

        assertThat(client(Duration.ofSeconds(2)).findPublishSession(CONNECTION_ID)).isEqualTo(PublishSessionState.UNKNOWN);
    }

    @Test
    void malformedJsonIsUnknown() {
        respondJson(200, "{\"id\":");

        assertThat(client(Duration.ofSeconds(2)).findPublishSession(CONNECTION_ID)).isEqualTo(PublishSessionState.UNKNOWN);
    }

    @Test
    void sessionNotFoundIsAbsent() {
        respondJson(404, "{\"status\":\"error\",\"error\":\"session not found\"}");

        assertThat(client(Duration.ofSeconds(2)).findPublishSession(CONNECTION_ID)).isEqualTo(PublishSessionState.ABSENT);
    }

    @Test
    void routeNotFoundIsUnknown() {
        respond(404, "text/plain", "404 page not found");

        assertThat(client(Duration.ofSeconds(2)).findPublishSession(CONNECTION_ID)).isEqualTo(PublishSessionState.UNKNOWN);
    }

    @Test
    void otherJsonNotFoundIsUnknown() {
        respondJson(404, "{\"status\":\"error\",\"error\":\"path not found\"}");

        assertThat(client(Duration.ofSeconds(2)).findPublishSession(CONNECTION_ID)).isEqualTo(PublishSessionState.UNKNOWN);
    }

    @Test
    void invalidContentTypeOkIsUnknown() {
        respond(200, "invalid-type", sessionJson(CONNECTION_ID.toString(), "publish", true));

        assertThat(client(Duration.ofSeconds(2)).findPublishSession(CONNECTION_ID)).isEqualTo(PublishSessionState.UNKNOWN);
    }

    @Test
    void invalidContentTypeNotFoundIsUnknown() {
        respond(404, "invalid-type", "{\"status\":\"error\",\"error\":\"session not found\"}");

        assertThat(client(Duration.ofSeconds(2)).findPublishSession(CONNECTION_ID)).isEqualTo(PublishSessionState.UNKNOWN);
    }

    @Test
    void badRequestIsUnknown() {
        respondJson(400, "{\"status\":\"error\",\"error\":\"invalid UUID length: 10\"}");

        assertThat(client(Duration.ofSeconds(2)).findPublishSession(CONNECTION_ID)).isEqualTo(PublishSessionState.UNKNOWN);
    }

    @Test
    void serverErrorIsUnknown() {
        respondJson(500, "{\"status\":\"error\",\"error\":\"boom\"}");

        assertThat(client(Duration.ofSeconds(2)).findPublishSession(CONNECTION_ID)).isEqualTo(PublishSessionState.UNKNOWN);
    }

    @Test
    void readTimeoutIsUnknown() {
        responder = exchange -> {
            try {
                Thread.sleep(1_500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            write(exchange, 200, "application/json", sessionJson(CONNECTION_ID.toString(), "publish", true));
        };

        assertThat(client(Duration.ofMillis(200)).findPublishSession(CONNECTION_ID)).isEqualTo(PublishSessionState.UNKNOWN);
    }

    @Test
    void connectionRefusedIsUnknown() throws IOException {
        assertThat(refusedClient().findPublishSession(CONNECTION_ID)).isEqualTo(PublishSessionState.UNKNOWN);
    }

    // ---- 연결 종료 (ST-T045, ST-D038) ----

    @Test
    void acceptedKickIsStopped() {
        respondJson(200, "{\"status\":\"ok\"}");

        assertThat(client(Duration.ofSeconds(2)).kick(CONNECTION_ID)).isEqualTo(MediaKickResult.STOPPED);
        assertThat(requestedMethod.get()).isEqualTo("POST");
        assertThat(requestedPath.get()).isEqualTo("/v3/webrtc/sessions/kick/" + CONNECTION_ID);
        assertThat(authorization.get()).startsWith("Basic ");
    }

    @Test
    void kickOfMissingSessionIsStopped() {
        respondJson(404, "{\"status\":\"error\",\"error\":\"session not found\"}");

        assertThat(client(Duration.ofSeconds(2)).kick(CONNECTION_ID)).isEqualTo(MediaKickResult.STOPPED);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
            "text/plain|404 page not found", "invalid-type|{\"error\":\"session not found\"}",
            "application/json|{\"error\":\"path not found\"}", "application/json|{\"status\":\"error\"}",
            "application/json|{\"error\":"})
    void otherNotFoundIsNotStopConfirmation(String contentType, String body) {
        respond(404, contentType, body);

        assertThat(client(Duration.ofSeconds(2)).kick(CONNECTION_ID)).isEqualTo(MediaKickResult.FAILED);
    }

    @ParameterizedTest
    @ValueSource(ints = {201, 302, 400, 401, 403})
    void otherResponseOfKickIsFailed(int status) {
        respondJson(status, "{\"status\":\"error\",\"error\":\"session not found\"}");

        assertThat(client(Duration.ofSeconds(2)).kick(CONNECTION_ID)).isEqualTo(MediaKickResult.FAILED);
    }

    @ParameterizedTest
    @ValueSource(ints = {500, 502, 503, 504})
    void serverErrorOfKickIsRetryable(int status) {
        respondJson(status, "{\"status\":\"error\",\"error\":\"boom\"}");

        assertThat(client(Duration.ofSeconds(2)).kick(CONNECTION_ID)).isEqualTo(MediaKickResult.RETRYABLE);
    }

    @Test
    void readTimeoutOfKickIsRetryable() {
        responder = exchange -> {
            try {
                Thread.sleep(1_500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            write(exchange, 200, "application/json", "{\"status\":\"ok\"}");
        };

        assertThat(client(Duration.ofMillis(200)).kick(CONNECTION_ID)).isEqualTo(MediaKickResult.RETRYABLE);
    }

    @Test
    void connectionRefusedOfKickIsRetryable(CapturedOutput output) throws IOException {
        assertThat(refusedClient().kick(CONNECTION_ID)).isEqualTo(MediaKickResult.RETRYABLE);
        // 예외 메시지에는 식별자가 든 요청 URL이 있다
        assertThat(output.getAll()).contains("MediaMTX 세션 종료 실패").doesNotContain(CONNECTION_ID.toString());
    }

    /** 응답 본문을 읽다 연결이 끊긴 것도 통신 실패다. */
    @Test
    void brokenBodyOfKickIsRetryable() {
        responder = exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(404, 100);
            exchange.getResponseBody().write('{');
            exchange.getResponseBody().flush();
            exchange.close();
        };

        assertThat(client(Duration.ofSeconds(2)).kick(CONNECTION_ID)).isEqualTo(MediaKickResult.RETRYABLE);
    }

    private static MediaMtxSessionClient refusedClient() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return new MediaMtxSessionClient(new MediaMtxProperties(
                    URI.create("http://127.0.0.1:" + socket.getLocalPort()), Duration.ofSeconds(1),
                    Duration.ofSeconds(1)), PUBLISH);
        }
    }

    private MediaMtxSessionClient client(Duration readTimeout) {
        URI base = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
        return new MediaMtxSessionClient(new MediaMtxProperties(base, Duration.ofSeconds(1), readTimeout), PUBLISH);
    }

    private static String sessionJson(String id, String state, boolean established) {
        return "{\"id\":\"" + id + "\",\"created\":\"2026-12-07T10:00:00Z\",\"remoteAddr\":\"10.251.0.1:5000\","
                + "\"peerConnectionEstablished\":" + established + ",\"state\":\"" + state + "\","
                + "\"path\":\"live/0123456789abcdef0123456789abcdef\",\"query\":\"\",\"inboundBytes\":100}";
    }

    private void respondJson(int status, String body) {
        respond(status, "application/json; charset=utf-8", body);
    }

    private void respond(int status, String contentType, String body) {
        responder = exchange -> write(exchange, status, contentType, body);
    }

    private static void write(com.sun.net.httpserver.HttpExchange exchange, int status, String contentType, String body)
            throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", contentType);
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
