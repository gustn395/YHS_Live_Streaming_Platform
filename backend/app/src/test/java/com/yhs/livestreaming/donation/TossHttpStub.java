package com.yhs.livestreaming.donation;

import com.jayway.jsonpath.JsonPath;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 결제 승인·조회 API만 흉내 내는 로컬 HTTP 서버(DN-D062 (1)). 실제 {@code TossPaymentsClient}가 HTTP로 부른다. 응답은 {@code paymentKey}마다 정하고,
 * 정하지 않은 결제는 Toss처럼 404 {@code NOT_FOUND_PAYMENT}다.
 */
final class TossHttpStub implements AutoCloseable {

    static final String CARD_NUMBER = "43301234****123*";
    static final String PHONE = "01098765432";
    /** 요청을 받고 응답 없이 연결을 끊는다. */
    static final Reply NO_RESPONSE = new Reply(-1, null);
    private static final Reply NOT_FOUND = new Reply(404, "{\"code\":\"NOT_FOUND_PAYMENT\",\"message\":\"없는 결제\"}");

    record Reply(int status, String body) {
    }

    final Map<String, Reply> approvals = new ConcurrentHashMap<>();
    final Map<String, Reply> lookups = new ConcurrentHashMap<>();
    final List<String> approved = new CopyOnWriteArrayList<>();
    final List<String> lookedUp = new CopyOnWriteArrayList<>();
    private final ExecutorService threads = Executors.newCachedThreadPool();
    private final HttpServer server;

    TossHttpStub() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
        server.setExecutor(threads);
        server.createContext("/v1/payments/", this::handle);
        server.start();
    }

    String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    /** 쓰지 않는 결제정보와 개인정보까지 담은 Payment 객체. */
    static Reply payment(String paymentKey, Object orderId, String status, long amount, long balance) {
        return new Reply(200, """
                {"mId":"tvivarepublica","version":"2022-11-16","paymentKey":"%s","orderId":"%s","status":"%s",
                "totalAmount":%d,"balanceAmount":%d,"currency":"KRW","method":"카드",
                "requestedAt":"2026-12-26T10:00:00+09:00","approvedAt":"2026-12-26T10:00:05+09:00",
                "card":{"number":"%s","approveNo":"00000000"},"mobilePhone":{"customerMobilePhone":"%s"}}
                """.formatted(paymentKey, orderId, status, amount, balance, CARD_NUMBER, PHONE));
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            String last = exchange.getRequestURI().getPath().substring("/v1/payments/".length());
            Reply reply;
            if (exchange.getRequestMethod().equals("POST") && last.equals("confirm")) {
                String key = JsonPath.read(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8),
                        "$.paymentKey");
                approved.add(key);
                reply = approvals.getOrDefault(key, NOT_FOUND);
            } else {
                lookedUp.add(last);
                reply = lookups.getOrDefault(last, NOT_FOUND);
            }
            if (reply == NO_RESPONSE) {
                return;
            }
            byte[] body = reply.body().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json;charset=UTF-8");
            exchange.sendResponseHeaders(reply.status(), body.length);
            exchange.getResponseBody().write(body);
        }
    }

    @Override
    public void close() {
        server.stop(0);
        threads.shutdownNow();
    }
}
