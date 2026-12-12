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
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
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

    // ---- 경로의 송출자 (ST-D044) ----

    private static final String PATH_ID = "0123456789abcdef0123456789abcdef";

    private static String pathJson(boolean ready, String source) {
        return "{\"name\":\"live/" + PATH_ID + "\",\"ready\":" + ready + ",\"source\":" + source + "}";
    }

    private static String source(String type, Object id) {
        return "{\"type\":\"" + type + "\",\"id\":\"" + id + "\"}";
    }

    private PublishSessionState pathPublisher() {
        return client(Duration.ofSeconds(2)).findPathPublisher(PATH_ID, CONNECTION_ID);
    }

    @Test
    void readyPathWithSameWebRtcSourceIsPublishing() {
        respondJson(200, pathJson(true, source("webRTCSession", CONNECTION_ID)));

        assertThat(pathPublisher()).isEqualTo(PublishSessionState.PUBLISHING);
        assertThat(requestedPath.get()).isEqualTo("/v3/paths/get/live/" + PATH_ID);
    }

    @Test
    void pathThatIsNotPublishedByThatConnectionIsUnknown() {
        for (String body : new String[] {
                pathJson(false, source("webRTCSession", CONNECTION_ID)),
                pathJson(true, source("webRTCSession", UUID.randomUUID())),
                pathJson(true, source("rtspSession", CONNECTION_ID)),
                pathJson(true, "null"), "{}", "{\"name\":"}) {
            respondJson(200, body);
            assertThat(pathPublisher()).as(body).isEqualTo(PublishSessionState.UNKNOWN);
        }
        respondJson(404, "{\"status\":\"error\",\"error\":\"path not found\"}");
        assertThat(pathPublisher()).isEqualTo(PublishSessionState.UNKNOWN);
        respondJson(401, "{\"status\":\"error\",\"error\":\"authentication error\"}");
        assertThat(pathPublisher()).isEqualTo(PublishSessionState.UNKNOWN);
    }

    @Test
    void pathLookupOutageIsUnavailable() throws IOException {
        respondJson(500, "{\"status\":\"error\",\"error\":\"boom\"}");
        assertThat(pathPublisher()).isEqualTo(PublishSessionState.UNAVAILABLE);

        assertThat(refusedClient().findPathPublisher(PATH_ID, CONNECTION_ID)).isEqualTo(PublishSessionState.UNAVAILABLE);
    }

    @Test
    void missingPathIsNotLoggedAsAFailure(CapturedOutput output) {
        respondJson(404, "{\"status\":\"error\",\"error\":\"path not found\"}");
        pathPublisher();
        assertThat(output).doesNotContain("실패");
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
    void serverErrorIsUnavailable() {
        respondJson(500, "{\"status\":\"error\",\"error\":\"boom\"}");

        assertThat(client(Duration.ofSeconds(2)).findPublishSession(CONNECTION_ID)).isEqualTo(PublishSessionState.UNAVAILABLE);
    }

    @Test
    void readTimeoutIsUnavailable() {
        responder = exchange -> {
            try {
                Thread.sleep(1_500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            write(exchange, 200, "application/json", sessionJson(CONNECTION_ID.toString(), "publish", true));
        };

        assertThat(client(Duration.ofMillis(200)).findPublishSession(CONNECTION_ID)).isEqualTo(PublishSessionState.UNAVAILABLE);
    }

    @Test
    void connectionRefusedIsUnavailable() throws IOException {
        assertThat(refusedClient().findPublishSession(CONNECTION_ID)).isEqualTo(PublishSessionState.UNAVAILABLE);
    }

    @Test
    void brokenBodyIsUnavailable() {
        responder = exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, 100);
            exchange.getResponseBody().write('{');
            exchange.getResponseBody().flush();
            exchange.close();
        };

        assertThat(client(Duration.ofSeconds(2)).findPublishSession(CONNECTION_ID)).isEqualTo(PublishSessionState.UNAVAILABLE);
    }

    // ---- 송출 목록 (ST-T024, ST-D041) ----

    @Test
    void listReadsEveryPageAndKeepsOnlyEstablishedPublishers() {
        UUID second = UUID.randomUUID();
        List<String> requested = new CopyOnWriteArrayList<>();
        responder = exchange -> {
            requested.add(exchange.getRequestURI().toString());
            boolean first = exchange.getRequestURI().getQuery().contains("page=0");
            write(exchange, 200, "application/json", first
                    ? page(2, sessionJson(CONNECTION_ID.toString(), "publish", true),
                            sessionJson(UUID.randomUUID().toString(), "read", true),
                            sessionJson(UUID.randomUUID().toString(), "publish", false))
                    : page(2, sessionJson(second.toString(), "publish", true)));
        };

        assertThat(client(Duration.ofSeconds(2)).findPublishingConnections()).hasValueSatisfying(
                ids -> assertThat(ids).containsExactly(CONNECTION_ID, second));
        assertThat(requested).containsExactly("/v3/webrtc/sessions/list?itemsPerPage=100&page=0",
                "/v3/webrtc/sessions/list?itemsPerPage=100&page=1");
    }

    @Test
    void emptyListIsKnownToHaveNoPublisher() {
        respondJson(200, "{\"itemCount\":0,\"pageCount\":0,\"items\":[]}");

        assertThat(client(Duration.ofSeconds(2)).findPublishingConnections()).hasValue(List.of());
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 401, 404, 500, 503})
    void listIsUnknownWhenAnyPageFails(int status) {
        responder = exchange -> {
            if (exchange.getRequestURI().getQuery().contains("page=0")) {
                write(exchange, 200, "application/json",
                        page(2, sessionJson(CONNECTION_ID.toString(), "publish", true)));
            } else {
                write(exchange, status, "application/json", "{\"status\":\"error\",\"error\":\"boom\"}");
            }
        };

        assertThat(client(Duration.ofSeconds(2)).findPublishingConnections()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{", "{}", "{\"pageCount\":1}", "{\"items\":[]}", "{\"pageCount\":1,\"items\":[null]}",
            "{\"pageCount\":1,\"items\":[{\"id\":\"x\",\"state\":\"publish\",\"peerConnectionEstablished\":true}]}",
            "{\"pageCount\":1,\"items\":[{\"state\":\"publish\",\"peerConnectionEstablished\":true}]}",
            "{\"pageCount\":1,\"items\":[{\"id\":\"6b1f2a3c-4d5e-4f60-8a7b-9c0d1e2f3a4b\",\"state\":\"publish\"}]}"})
    void malformedListIsUnknown(String body) {
        respondJson(200, body);

        assertThat(client(Duration.ofSeconds(2)).findPublishingConnections()).isEmpty();
    }

    @Test
    void listIsUnknownWhenUnreachable(CapturedOutput output) throws IOException {
        MediaMtxSessionClient client = refusedClient();

        assertThat(client.findPublishingConnections()).isEmpty();
        assertThat(client.findPublishingConnections()).isEmpty();
        assertThat(output.getAll().split("MediaMTX 세션 목록 조회 실패", -1)).hasSize(2); // 반복 로그는 한 번(ST-D039 (5))
    }

    @Test
    void recoveryIsLoggedOnceAfterFailure(CapturedOutput output) {
        MediaMtxSessionClient client = client(Duration.ofSeconds(2));
        respondJson(500, "{}");
        client.findPublishSession(CONNECTION_ID);
        respondJson(404, "{\"status\":\"error\",\"error\":\"session not found\"}");
        client.findPublishSession(CONNECTION_ID);
        client.findPublishSession(CONNECTION_ID);

        assertThat(output.getAll().split("MediaMTX 세션 조회 복구", -1)).hasSize(2);
        assertThat(output.getAll()).doesNotContain(CONNECTION_ID.toString());
    }

    @Test
    void pageCountThatKeepsGrowingStopsAtPageLimit() { // 비정상 페이지 정보로 끝없이 읽지 않는다
        List<String> requested = new CopyOnWriteArrayList<>();
        responder = exchange -> {
            requested.add(exchange.getRequestURI().toString());
            int current = Integer.parseInt(exchange.getRequestURI().getQuery().replaceAll(".*page=(\\d+).*", "$1"));
            if (requested.size() > MediaMtxSessionClient.MAX_PAGES + 5) { // 방어가 없을 때도 테스트가 끝나도록
                write(exchange, 500, "application/json", "{}");
                return;
            }
            write(exchange, 200, "application/json", page(current + 2));
        };

        assertThat(client(Duration.ofSeconds(2)).findPublishingConnections()).isEmpty();
        assertThat(requested).hasSize(MediaMtxSessionClient.MAX_PAGES);
    }

    @Test
    void publisherListDoesNotNeedPathField() { // 시청자 수 집계에 필요한 path를 송출 목록(ST-D041)에 요구하지 않는다
        respondJson(200, page(1, "{\"id\":\"" + CONNECTION_ID + "\",\"state\":\"publish\",\"peerConnectionEstablished\":true}"));

        assertThat(client(Duration.ofSeconds(2)).findPublishingConnections()).hasValue(List.of(CONNECTION_ID));
    }

    @Test
    void negativePageCountIsMalformed() {
        respondJson(200, page(-1, sessionJson(CONNECTION_ID.toString(), "publish", true)));

        assertThat(client(Duration.ofSeconds(2)).findPublishingConnections()).isEmpty();
    }

    // ---- 시청자 수 (ST-T050, ST-D045) ----

    private static final String OTHER_PATH = "fedcba9876543210fedcba9876543210";

    private static String viewerJson(Object id, String path, boolean established) {
        return "{\"id\":\"" + id + "\",\"peerConnectionEstablished\":" + established + ",\"state\":\"read\","
                + "\"path\":\"live/" + path + "\",\"query\":\"\"}";
    }

    @Test
    void countsOnlyEstablishedReadSessionsOfThatPathAcrossPages() {
        UUID viewer = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        responder = exchange -> write(exchange, 200, "application/json",
                exchange.getRequestURI().getQuery().contains("page=0")
                        ? page(2, viewerJson(viewer, PATH_ID, true),
                                viewerJson(UUID.randomUUID(), PATH_ID, false), // 연결 미성립
                                viewerJson(UUID.randomUUID(), OTHER_PATH, true), // 다른 경로
                                sessionJson(CONNECTION_ID.toString(), "publish", true)) // 송출
                        : page(2, viewerJson(viewer, PATH_ID, true), // 페이지 경계가 밀려 다시 나온 같은 세션
                                viewerJson(second, PATH_ID, true)));

        assertThat(client(Duration.ofSeconds(2)).countViewers(PATH_ID)).hasValue(2);
    }

    @Test
    void noViewerIsZero() {
        respondJson(200, "{\"itemCount\":0,\"pageCount\":0,\"items\":[]}");

        assertThat(client(Duration.ofSeconds(2)).countViewers(PATH_ID)).hasValue(0);
    }

    @ParameterizedTest
    @ValueSource(ints = {401, 404, 500, 503})
    void viewerCountIsUnknownWhenAnyPageFails(int status) {
        responder = exchange -> {
            if (exchange.getRequestURI().getQuery().contains("page=0")) {
                write(exchange, 200, "application/json", page(2, viewerJson(UUID.randomUUID(), PATH_ID, true)));
            } else {
                write(exchange, status, "application/json", "{\"status\":\"error\",\"error\":\"boom\"}");
            }
        };

        assertThat(client(Duration.ofSeconds(2)).countViewers(PATH_ID)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{", "{}", "{\"pageCount\":1,\"items\":[null]}",
            "{\"pageCount\":1,\"items\":[{\"id\":\"x\",\"state\":\"read\",\"peerConnectionEstablished\":true,"
                    + "\"path\":\"live/0123456789abcdef0123456789abcdef\"}]}",
            "{\"pageCount\":1,\"items\":[{\"id\":\"6b1f2a3c-4d5e-4f60-8a7b-9c0d1e2f3a4b\",\"state\":\"read\","
                    + "\"peerConnectionEstablished\":true}]}"})
    void malformedListGivesNoViewerCount(String body) {
        respondJson(200, body);

        assertThat(client(Duration.ofSeconds(2)).countViewers(PATH_ID)).isEmpty();
    }

    @Test
    void viewerCountIsUnknownWhenUnreachable() throws IOException {
        assertThat(refusedClient().countViewers(PATH_ID)).isEmpty();
    }

    private static String page(int pageCount, String... items) {
        return "{\"itemCount\":" + items.length + ",\"pageCount\":" + pageCount + ",\"items\":["
                + String.join(",", items) + "]}";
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
                    Duration.ofSeconds(1)), PUBLISH, java.time.Clock.systemUTC());
        }
    }

    private MediaMtxSessionClient client(Duration readTimeout) {
        URI base = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
        return new MediaMtxSessionClient(new MediaMtxProperties(base, Duration.ofSeconds(1), readTimeout), PUBLISH,
                java.time.Clock.systemUTC());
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
