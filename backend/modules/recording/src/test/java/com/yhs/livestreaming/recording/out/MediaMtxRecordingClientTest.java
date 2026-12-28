package com.yhs.livestreaming.recording.out;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.yhs.livestreaming.recording.app.ControlResult;
import com.yhs.livestreaming.recording.app.MediaClock;
import com.yhs.livestreaming.recording.app.MediaPath;
import com.yhs.livestreaming.recording.app.MediaPath.State;
import com.yhs.livestreaming.recording.app.MediaPath.VideoCodec;
import com.yhs.livestreaming.recording.app.RecordingProperties;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
 * Control API 호출과 판정(RC-D025·RC-D032). RC-T010·RC-T012의 Control API 몫이다. 응답 모양은 MediaMTX v1.21.4 실측(2026-12-27)이다:
 * 명시 설정 없음은 404 "path configuration not found", 이미 있으면 400 "path already exists", 설정이 없는 삭제는 404 "path not found".
 */
@ExtendWith(OutputCaptureExtension.class)
class MediaMtxRecordingClientTest {

    private static final String HEX = "0123456789abcdef0123456789abcdef";
    private static final String PATH = "live/" + HEX;
    private static final String API_SECRET = "api-secret-0123456789abcdefghijklmno";

    private final MediaClock mediaClock = new MediaClock();
    private HttpServer server;
    private final List<String> requests = new ArrayList<>();
    private final List<String> authorizations = new ArrayList<>();
    /** 명시적 경로 설정(MediaMTX 메모리). */
    private final Map<String, String> configs = new HashMap<>();
    private String defaults = "\"record\":true,\"maxReaders\":0,\"name\":\"\"";
    private String pathBody;
    private int pathStatus = 200;
    private int failStatus;
    private long delayMillis;
    /** 느린 PC에서 정상 응답이 끊기지 않게 넉넉히 둔다. 시간 초과를 보는 테스트만 줄인다. */
    private Duration readTimeout = Duration.ofSeconds(10);
    /** 처리한 뒤 응답을 잃는다. */
    private boolean dropResponse;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::handle);
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private void handle(HttpExchange exchange) throws IOException {
        String request = exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath();
        requests.add(request);
        authorizations.add(exchange.getRequestHeaders().getFirst("Authorization"));
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        try {
            Thread.sleep(delayMillis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
        if (failStatus != 0) {
            respond(exchange, failStatus, "{\"status\":\"error\",\"error\":\"boom\"}");
        } else if (request.equals("GET /v3/paths/get/" + PATH)) {
            respond(exchange, pathStatus, pathBody);
        } else if (request.equals("GET /v3/config/pathdefaults/get")) {
            respond(exchange, 200, "{" + defaults + "}");
        } else if (request.equals("GET /v3/config/paths/get/" + PATH)) {
            respond(exchange, configs.containsKey(PATH) ? 200 : 404,
                    configs.getOrDefault(PATH, "{\"status\":\"error\",\"error\":\"path configuration not found\"}"));
        } else if (request.equals("POST /v3/config/paths/add/" + PATH)) {
            assertThat(body).isEqualTo("{\"record\":false}");
            boolean added = configs.putIfAbsent(PATH, ours()) == null;
            if (dropResponse) {
                exchange.close();
                return;
            }
            respond(exchange, added ? 200 : 400,
                    added ? "{\"status\":\"ok\"}" : "{\"status\":\"error\",\"error\":\"path already exists\"}");
        } else if (request.equals("DELETE /v3/config/paths/delete/" + PATH)) {
            respond(exchange, configs.remove(PATH) != null ? 200 : 404, "{\"status\":\"error\",\"error\":\"path not found\"}");
        } else {
            respond(exchange, 500, "{}");
        }
    }

    private String ours() {
        return "{\"record\":false,\"maxReaders\":0,\"name\":\"" + PATH + "\"}";
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private MediaMtxRecordingClient client() {
        return client(server.getAddress().getPort());
    }

    private MediaMtxRecordingClient client(int port) {
        return new MediaMtxRecordingClient(new RecordingProperties("hook-secret-0123456789abcdefghijklm",
                "streaming-secret-0123456789abcdefgh", API_SECRET, null, URI.create("http://127.0.0.1:" + port), null,
                readTimeout, null, null, null, null, null), mediaClock);
    }

    private void publishing(String tracks) {
        pathBody = "{\"available\":true,\"availableTime\":\"2026-12-27T09:31:47.978342183Z\","
                + "\"source\":{\"type\":\"webRTCSession\",\"id\":\"c1\"},\"tracks\":" + tracks + "}";
    }

    // ---- 경로와 코덱 ----

    @Test
    void readsTheCurrentConnectionAndSendsTheControlSecret() {
        publishing("[\"Opus\",\"H264\"]");

        assertThat(client().findPath(HEX)).isEqualTo(MediaPath.publishing("c1",
                Instant.parse("2026-12-27T09:31:47.978342183Z"), VideoCodec.H264));
        assertThat(authorizations).containsExactly("Basic " + Base64.getEncoder()
                .encodeToString(("yhs-backend:" + API_SECRET).getBytes(StandardCharsets.UTF_8)));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "[\"H264\"]|H264",
            "[\"Opus\",\"VP8\"]|UNSUPPORTED",
            "[\"VP9\"]|UNSUPPORTED",
            "[\"AV1\",\"Opus\"]|UNSUPPORTED",
            "[\"H265\"]|UNSUPPORTED",
            "[\"H264\",\"VP8\"]|UNSUPPORTED",
            "[\"Opus\"]|UNDETERMINED",
            "[]|UNDETERMINED",
            "null|UNDETERMINED",
            "[\"NewCodec\"]|UNDETERMINED"})
    void judgesTheVideoCodec(String tracks, VideoCodec expected) {
        publishing(tracks);

        assertThat(client().findPath(HEX).codec()).isEqualTo(expected);
    }

    @Test
    void onlyAnAnswerProvesThatNothingIsPublished() {
        pathBody = "{\"available\":false,\"availableTime\":null,\"source\":null,\"tracks\":[]}";
        assertThat(client().findPath(HEX).state()).isEqualTo(State.IDLE);
        pathStatus = 404;
        pathBody = "{\"status\":\"error\",\"error\":\"path not found\"}";
        assertThat(client().findPath(HEX).state()).isEqualTo(State.IDLE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"available\":true}", "{\"available\":true,\"availableTime\":\"x\",\"source\":{\"id\":\"c1\"}}",
            "{\"available\":true,\"availableTime\":\"2026-12-27T09:31:47Z\",\"source\":null}", "[]", "{\"avail"})
    void incompleteAnswersAreUnknown(String body) {
        pathBody = body;

        assertThat(client().findPath(HEX).state()).isEqualTo(State.UNKNOWN);
    }

    @ParameterizedTest
    @CsvSource({"401, UNKNOWN, FAILED", "404, UNKNOWN, FAILED", "500, UNAVAILABLE, UNAVAILABLE"})
    void separatesRefusalsFromOutages(int status, State path, ControlResult control) {
        failStatus = status;

        assertThat(client().findPath(HEX).state()).isEqualTo(path);
        assertThat(client().ensureStopped(HEX)).isEqualTo(control);
        assertThat(client().removeStop(HEX)).isEqualTo(control);
    }

    @Test
    void timeoutsAndRefusedConnectionsAreOutages() {
        delayMillis = 800;
        readTimeout = Duration.ofMillis(300);
        assertThat(client().findPath(HEX).state()).isEqualTo(State.UNAVAILABLE);
        assertThat(client().ensureStopped(HEX)).isEqualTo(ControlResult.UNAVAILABLE);
        server.stop(0);
        assertThat(client().findPath(HEX).state()).isEqualTo(State.UNAVAILABLE);
    }

    // ---- 중지 설정 ----

    @Test
    void addsTheStopOnceAndIsIdempotent() {
        assertThat(client().ensureStopped(HEX)).isEqualTo(ControlResult.DONE);
        assertThat(client().ensureStopped(HEX)).isEqualTo(ControlResult.DONE);

        assertThat(configs).containsEntry(PATH, ours());
        assertThat(requests).filteredOn(request -> request.startsWith("POST")).hasSize(1);
        assertThat(requests).noneMatch(request -> request.contains("replace") || request.contains("patch"));
    }

    @Test
    void recoversWhenTheResponseOfTheAddWasLost() {
        dropResponse = true;
        assertThat(client().ensureStopped(HEX)).isEqualTo(ControlResult.UNAVAILABLE);
        dropResponse = false;

        assertThat(client().ensureStopped(HEX)).isEqualTo(ControlResult.DONE);
        assertThat(client().removeStop(HEX)).isEqualTo(ControlResult.DONE);
        assertThat(configs).isEmpty();
    }

    /** 처음 멈출 때는 요청 하나로 끝낸다(RC-D037). 되풀이해도 결과가 같고 설정을 덮지 않는다. */
    @Test
    void addStopSendsOneRequestAndIsIdempotent() {
        assertThat(client().addStop(HEX)).isEqualTo(ControlResult.DONE);
        assertThat(requests).containsExactly("POST /v3/config/paths/add/" + PATH);

        assertThat(client().addStop(HEX)).isEqualTo(ControlResult.DONE);
        assertThat(requests).containsExactly("POST /v3/config/paths/add/" + PATH,
                "POST /v3/config/paths/add/" + PATH, "GET /v3/config/paths/get/" + PATH);
        assertThat(configs).containsEntry(PATH, ours());
    }

    @Test
    void addStopRecoversWhenItsResponseWasLostOrMediaMtxRestarted() {
        dropResponse = true;
        assertThat(client().addStop(HEX)).isEqualTo(ControlResult.UNAVAILABLE);
        dropResponse = false;
        assertThat(client().addStop(HEX)).isEqualTo(ControlResult.DONE);

        configs.clear(); // MediaMTX가 재시작하면 설정이 사라진다
        assertThat(client().ensureStopped(HEX)).isEqualTo(ControlResult.DONE);
        assertThat(configs).containsEntry(PATH, ours());
    }

    @Test
    void addStopKeepsSettingsItDidNotMake() {
        String foreign = "{\"record\":true,\"maxReaders\":7,\"name\":\"" + PATH + "\"}";
        configs.put(PATH, foreign);

        assertThat(client().addStop(HEX)).isEqualTo(ControlResult.FOREIGN);
        assertThat(configs).containsEntry(PATH, foreign);
    }

    @ParameterizedTest
    @CsvSource({"401, FAILED", "500, UNAVAILABLE"})
    void addStopSeparatesRefusalsFromOutages(int status, ControlResult expected) {
        failStatus = status;

        assertThat(client().addStop(HEX)).isEqualTo(expected);
        assertThat(requests).as("거부된 요청을 다른 요청으로 되풀이하지 않는다").hasSize(1);
    }

    @Test
    void neverOverwritesOrDeletesSettingsItDidNotMake() {
        String foreign = "{\"record\":true,\"maxReaders\":7,\"name\":\"" + PATH + "\"}";
        configs.put(PATH, foreign);

        assertThat(client().ensureStopped(HEX)).isEqualTo(ControlResult.FOREIGN);
        assertThat(client().removeStop(HEX)).isEqualTo(ControlResult.FOREIGN);
        assertThat(configs).containsEntry(PATH, foreign);

        String foreignStopped = foreign.replace("true", "false");
        configs.put(PATH, foreignStopped);
        assertThat(client().ensureStopped(HEX)).as("녹화는 이미 꺼져 있다").isEqualTo(ControlResult.DONE);
        assertThat(client().removeStop(HEX)).isEqualTo(ControlResult.FOREIGN);
        assertThat(configs).containsEntry(PATH, foreignStopped);
    }

    @Test
    void removingAnAbsentStopIsDone() {
        assertThat(client().removeStop(HEX)).isEqualTo(ControlResult.DONE);
        assertThat(requests).noneMatch(request -> request.startsWith("DELETE"));
    }

    @Test
    void keepsSecretsAndPathsOutOfTheLog(CapturedOutput output) {
        failStatus = 401;
        client().findPath(HEX);
        client().ensureStopped(HEX);

        assertThat(output.getAll()).doesNotContain(API_SECRET, HEX, "Basic ");
    }

    @Test
    void everyAnswerMeasuresTheClock() {
        long before = mediaClock.now();
        assertThat(client().sampleClock()).isTrue();
        assertThat(mediaClock.hasSampleSince(before)).isTrue();

        long again = mediaClock.now();
        pathBody = "{}";
        client().findPath(HEX);
        assertThat(mediaClock.hasSampleSince(again)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "Date: yesterday\r\n", "Date: 2026-12-27T09:00:00Z\r\n", "Date: \r\n"})
    void missingOrMalformedDateIsNotAMeasurement(String header) throws Exception {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            Thread answer = new Thread(() -> {
                try (Socket peer = socket.accept()) {
                    peer.getInputStream().read(new byte[4096]);
                    peer.getOutputStream().write(("HTTP/1.1 200 OK\r\n" + header
                            + "Content-Type: application/json\r\nContent-Length: 2\r\nConnection: close\r\n\r\n{}")
                            .getBytes(StandardCharsets.UTF_8));
                    peer.getOutputStream().flush();
                } catch (IOException ex) {
                    throw new UncheckedIOException(ex);
                }
            });
            answer.start();

            assertThat(client(socket.getLocalPort()).sampleClock()).as("통신은 성공").isTrue();
            answer.join();
        }
        assertThat(mediaClock.hasSampleSince(mediaClock.now() - Duration.ofMinutes(1).toNanos())).isFalse();
    }

    @Test
    void failedCallIsNotAMeasurement() {
        delayMillis = 1_000;
        readTimeout = Duration.ofMillis(300);
        long before = mediaClock.now();
        assertThat(client().sampleClock()).isFalse();
        assertThat(mediaClock.hasSampleSince(before)).isFalse();
    }
}
