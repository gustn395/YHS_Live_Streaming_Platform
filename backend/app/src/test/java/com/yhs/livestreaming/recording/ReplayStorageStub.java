package com.yhs.livestreaming.recording;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

/** 객체 확인에 정한 답을 하는 로컬 Storage. 업로드 실행기의 정리 요청에는 빈 목록으로 답하고 기록하지 않는다. */
final class ReplayStorageStub {

    interface Answer {
        void write(HttpExchange exchange) throws IOException;
    }

    static final Answer PRESENT = exchange -> respond(exchange, 206, "x");
    static final Answer ABSENT = exchange -> respond(exchange, 404, "<Error><Code>NoSuchKey</Code></Error>");

    final List<String> checkedPaths = new CopyOnWriteArrayList<>();
    volatile Answer answer = PRESENT;
    private final HttpServer server;

    ReplayStorageStub() {
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
        server.setExecutor(Executors.newCachedThreadPool(task -> {
            Thread thread = new Thread(task, "replay-storage-stub");
            thread.setDaemon(true);
            return thread;
        }));
        server.createContext("/", exchange -> {
            try (exchange) {
                if (exchange.getRequestURI().getPath().startsWith("/replays/recordings/")) {
                    checkedPaths.add(exchange.getRequestURI().getPath());
                    answer.write(exchange);
                } else {
                    respond(exchange, 200, "<ListMultipartUploadsResult><IsTruncated>false</IsTruncated>"
                            + "</ListMultipartUploadsResult>");
                }
            }
        });
        server.start();
    }

    static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    String endpoint() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }
}
