package com.yhs.livestreaming.recording;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;

/** 송출 중인 경로를 테스트가 정하는 MediaMTX Control API 대역. 녹화 중지 설정은 없다고 답하고 바꾸지 못한다. */
final class MediaMtxStub implements AutoCloseable {

    private static final String LIVE = "/v3/paths/get/live/";

    private final Instant startedAt = Instant.now();
    private final Map<String, String> publishing = new ConcurrentHashMap<>();
    private final ExecutorService workers = Executors.newFixedThreadPool(4);
    private final HttpServer server;

    MediaMtxStub() {
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
        server.createContext("/v3/", this::answer);
        server.setExecutor(workers);
        server.start();
    }

    String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    void publish(String streamPathId, Instant availableAt) {
        publishing.put(streamPathId, """
                {"name": "live/%s", "available": true, "availableTime": "%s", "tracks": ["H264", "Opus"], \
                "inboundBytes": 1000, "source": {"type": "webRTCSession", "id": "%s"}}"""
                .formatted(streamPathId, availableAt, UUID.randomUUID()));
    }

    void stop(String streamPathId) {
        publishing.remove(streamPathId);
    }

    private void answer(HttpExchange exchange) throws IOException {
        try (exchange) {
            String path = exchange.getRequestURI().getPath();
            String body = null;
            if (path.startsWith(LIVE)) {
                body = publishing.get(path.substring(LIVE.length()));
            } else if (path.equals("/v3/paths/list")) {
                Map<String, String> now = Map.copyOf(publishing);
                body = "{\"itemCount\": %d, \"pageCount\": 1, \"items\": [%s]}".formatted(now.size(),
                        now.values().stream().collect(Collectors.joining(",")));
            } else if (path.equals("/v3/info")) {
                body = "{\"started\": \"" + startedAt + "\"}";
            } else if (path.equals("/v3/config/pathdefaults/get")) {
                body = "{\"record\": true}";
            }
            byte[] content = (body != null ? body : path.startsWith("/v3/paths/") ? "{\"error\": \"path not found\"}"
                    : "{\"error\": \"path configuration not found\"}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(body == null ? 404 : 200, content.length);
            exchange.getResponseBody().write(content);
        }
    }

    @Override
    public void close() {
        server.stop(0);
        workers.shutdownNow();
    }
}
