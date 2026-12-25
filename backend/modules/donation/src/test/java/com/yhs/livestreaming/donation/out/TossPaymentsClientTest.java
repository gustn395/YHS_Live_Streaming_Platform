package com.yhs.livestreaming.donation.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.yhs.livestreaming.donation.app.GatewayPayment;
import com.yhs.livestreaming.donation.app.GatewayPaymentStatus;
import com.yhs.livestreaming.donation.app.PaymentApprovalCommand;
import com.yhs.livestreaming.donation.app.PaymentApprovalResult;
import com.yhs.livestreaming.donation.app.PaymentLookupResult;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** DN-T020, DN-T014(클라이언트 몫): Toss 승인·조회 요청과 결과 분류(DN-D017), 타임아웃·재시도 없음(DN-D018), 키 비노출(DN-D019). */
@ExtendWith(OutputCaptureExtension.class)
class TossPaymentsClientTest {

    private static final String SECRET = TossPaymentsPropertiesTest.FAKE_KEY;
    private static final String BASIC = Base64.getEncoder().encodeToString((SECRET + ":").getBytes(StandardCharsets.UTF_8));
    private static final String PAYMENT_KEY = "tgen_20261224unitPaymentKey";
    private static final String ORDER_ID = "0d9f1c2e-6b7a-4c3d-8e5f-102938475610";
    private static final PaymentApprovalCommand COMMAND = new PaymentApprovalCommand(PAYMENT_KEY, ORDER_ID, 5_000);
    private static final Duration SHORT = Duration.ofMillis(400);
    private static final Duration LONG = Duration.ofSeconds(20);

    private final List<Request> requests = new CopyOnWriteArrayList<>();
    private final CountDownLatch finished = new CountDownLatch(1);
    private ExecutorService serverThreads;
    private HttpServer server;
    private volatile Responder responder;

    private record Request(String method, String path, String body, com.sun.net.httpserver.Headers headers) {
    }

    @FunctionalInterface
    private interface Responder {
        void respond(HttpExchange exchange) throws IOException, InterruptedException;
    }

    @BeforeEach
    void startServer() throws IOException {
        serverThreads = Executors.newCachedThreadPool();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(serverThreads);
        server.createContext("/", exchange -> {
            requests.add(new Request(exchange.getRequestMethod(), exchange.getRequestURI().getRawPath(),
                    new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8),
                    exchange.getRequestHeaders()));
            try {
                responder.respond(exchange);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } finally {
                exchange.close();
            }
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        finished.countDown();
        server.stop(0);
        serverThreads.shutdownNow();
    }

    // --- 승인 요청과 성공 ---

    @Test
    void approveSendsTheServerAmountWithAFixedIdempotencyKey() {
        json(200, payment("DONE"));

        PaymentApprovalResult result = client().approve(COMMAND);
        client().approve(COMMAND);
        client().approve(new PaymentApprovalCommand(PAYMENT_KEY, "another-order", 5_000));

        assertThat(result).isEqualTo(new PaymentApprovalResult.Approved(
                new GatewayPayment(PAYMENT_KEY, ORDER_ID, GatewayPaymentStatus.DONE, 5_000, "KRW", null, null,
                        false)));
        Request request = requests.get(0);
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.path()).isEqualTo("/v1/payments/confirm");
        assertThat(request.body()).contains("\"paymentKey\":\"" + PAYMENT_KEY + "\"", "\"orderId\":\"" + ORDER_ID + "\"",
                "\"amount\":5000");
        assertThat(request.headers().getFirst("Authorization")).isEqualTo("Basic " + BASIC);
        assertThat(request.headers().getFirst("Content-Type")).startsWith("application/json");
        String key = request.headers().getFirst("Idempotency-Key");
        assertThat(key).contains(ORDER_ID).hasSizeLessThanOrEqualTo(300);
        assertThat(requests.get(1).headers().getFirst("Idempotency-Key")).isEqualTo(key);
        assertThat(requests.get(2).headers().getFirst("Idempotency-Key")).isNotEqualTo(key);
    }

    @Test
    void theErrorReproductionHeaderIsNeverSent() {
        json(200, payment("DONE"));
        client().approve(COMMAND);
        client().findPayment(PAYMENT_KEY);
        assertThat(requests).hasSize(2)
                .allSatisfy(request -> assertThat(request.headers()).doesNotContainKey("Tosspayments-test-code"));
    }

    // --- 명확한 실패: 코드와 공식 HTTP 상태가 함께 맞을 때만 ---

    @ParameterizedTest
    @CsvSource({"403,REJECT_CARD_COMPANY", "403,REJECT_CARD_PAYMENT", "403,REJECT_ACCOUNT_PAYMENT",
            "400,INVALID_REJECT_CARD", "400,NOT_ALLOWED_POINT_USE"})
    void documentedRejectionsAreRejected(int status, String code) {
        json(status, error(code));
        assertThat(client().approve(COMMAND)).isEqualTo(new PaymentApprovalResult.Rejected(code));
        json(status, nestedError(code));
        assertThat(client().approve(COMMAND)).isEqualTo(new PaymentApprovalResult.Rejected(code));
    }

    @ParameterizedTest
    @CsvSource({"400,REJECT_CARD_COMPANY", "500,REJECT_CARD_PAYMENT", "401,REJECT_ACCOUNT_PAYMENT",
            "403,INVALID_REJECT_CARD", "404,NOT_ALLOWED_POINT_USE", "200,REJECT_CARD_COMPANY"})
    void rejectionCodesWithAnotherStatusAreUncertain(int status, String code) {
        json(status, error(code));
        assertUncertainOnce();
    }

    @ParameterizedTest
    @CsvSource({"403,FDS_ERROR", "400,NOT_AVAILABLE_PAYMENT", "404,NOT_FOUND_PAYMENT_SESSION", "404,NOT_FOUND_PAYMENT",
            "400,ALREADY_PROCESSED_PAYMENT", "400,ALREADY_PROCESSING_REQUEST", "400,PROVIDER_ERROR",
            "400,CARD_PROCESSING_ERROR", "403,EXCEED_MAX_ONE_DAY_AMOUNT", "400,INVALID_STOPPED_CARD", "403,INVALID_PASSWORD",
            "400,INVALID_REQUEST", "400,INVALID_API_KEY", "401,UNAUTHORIZED_KEY", "403,FORBIDDEN_REQUEST",
            "409,IDEMPOTENT_REQUEST_PROCESSING", "429,TOO_MANY_REQUESTS", "500,UNKNOWN_PAYMENT_ERROR",
            "500,FAILED_PAYMENT_INTERNAL_SYSTEM_PROCESSING", "403,SOME_NEW_CODE"})
    void otherErrorCodesAreUncertain(int status, String code) {
        json(status, error(code));
        assertUncertainOnce();
    }

    // --- 읽을 수 없는 응답 ---

    @ParameterizedTest
    @ValueSource(strings = {"READY", "IN_PROGRESS", "WAITING_FOR_DEPOSIT", "CANCELED", "PARTIAL_CANCELED", "ABORTED",
            "EXPIRED", "SOMETHING_NEW"})
    void approvalWithoutDoneIsUncertain(String status) {
        json(200, payment(status));
        assertUncertainOnce();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "null", "[]", "not json", "{\"paymentKey\":", "{}"})
    void unreadableSuccessBodyIsUncertain(String body) {
        json(200, body);
        assertUncertainOnce();
    }

    @ParameterizedTest
    @ValueSource(strings = {"paymentKey", "orderId", "status", "totalAmount", "currency"})
    void missingRequiredFieldIsUncertain(String field) {
        json(200, payment("DONE").replace("\"" + field + "\"", "\"renamed\""));
        assertUncertainOnce();
    }

    @ParameterizedTest
    @ValueSource(strings = {"5000.5", "1e30", "\"abc\"", "null"})
    void amountThatIsNotAnIntegerIsUncertain(String amount) {
        json(200, payment("DONE").replace("5000", amount));
        assertUncertainOnce();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "null", "[]", "<html>", "{}", "{\"error\":null}", "{\"code\":{}}"})
    void unreadableErrorBodyIsUncertain(String body) {
        json(403, body);
        assertUncertainOnce();
    }

    @ParameterizedTest
    @ValueSource(strings = {"text/html", "not a media type"})
    void nonJsonResponseIsUncertain(String contentType) {
        responder = exchange -> write(exchange, 200, contentType, payment("DONE"));
        assertUncertainOnce();
    }

    // --- 타임아웃·연결 오류. 승인 요청은 한 번만 보낸다 ---

    @Test
    void responseHeaderDelayIsUncertain() {
        responder = exchange -> finished.await(30, TimeUnit.SECONDS);
        assertTimeoutPreemptively(Duration.ofSeconds(10), this::assertShortTimeoutUncertain);
    }

    @Test
    void responseBodyThatStallsIsUncertain() {
        responder = exchange -> {
            startBody(exchange);
            finished.await(30, TimeUnit.SECONDS);
        };
        assertTimeoutPreemptively(Duration.ofSeconds(10), this::assertShortTimeoutUncertain);
    }

    /** 바이트가 계속 조금씩 와도 읽기 간격이 아니라 전체 시간으로 끊는다. */
    @Test
    void responseBodyThatTricklesIsUncertain() {
        responder = exchange -> {
            OutputStream body = startBody(exchange);
            while (!finished.await(50, TimeUnit.MILLISECONDS)) {
                body.write(' ');
                body.flush();
            }
        };
        assertTimeoutPreemptively(Duration.ofSeconds(10), this::assertShortTimeoutUncertain);
    }

    @Test
    void errorBodyThatStallsIsUncertain() {
        responder = exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(403, 0);
            exchange.getResponseBody().write("{\"code\":\"REJECT_CARD_COMPANY\"".getBytes(StandardCharsets.UTF_8));
            exchange.getResponseBody().flush();
            finished.await(30, TimeUnit.SECONDS);
        };
        assertTimeoutPreemptively(Duration.ofSeconds(10), this::assertShortTimeoutUncertain);
    }

    @Test
    void lookupUsesItsOwnTimeoutForTheBody() {
        responder = exchange -> {
            startBody(exchange);
            finished.await(30, TimeUnit.SECONDS);
        };
        assertTimeoutPreemptively(Duration.ofSeconds(10), () ->
                assertThat(client(LONG, SHORT).findPayment(PAYMENT_KEY)).isInstanceOf(PaymentLookupResult.Unavailable.class));
    }

    @Test
    void approvalDoesNotUseTheLookupTimeout() {
        responder = exchange -> {
            Thread.sleep(SHORT.toMillis() * 3);
            write(exchange, 200, "application/json", payment("DONE"));
        };
        assertThat(client(LONG, SHORT).approve(COMMAND)).isInstanceOf(PaymentApprovalResult.Approved.class);
    }

    @Test
    void gzipResponseIsRead() {
        responder = exchange -> {
            exchange.getResponseHeaders().set("Content-Encoding", "gzip");
            write(exchange, 200, "application/json", gzip(payment("DONE")));
        };
        assertThat(client().approve(COMMAND)).isInstanceOf(PaymentApprovalResult.Approved.class);
    }

    @Test
    void gzipBodyThatStallsIsUncertain() {
        responder = exchange -> {
            byte[] body = gzip(payment("DONE"));
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.getResponseHeaders().set("Content-Encoding", "gzip");
            exchange.sendResponseHeaders(200, 0);
            exchange.getResponseBody().write(body, 0, body.length / 2);
            exchange.getResponseBody().flush();
            finished.await(30, TimeUnit.SECONDS);
        };
        assertTimeoutPreemptively(Duration.ofSeconds(10), this::assertShortTimeoutUncertain);
    }

    /** RestClientException이 아닌 예외도 밖으로 던지지 않는다. 헤더에 쓸 수 없는 멱등키로 그런 예외를 만든다. */
    @Test
    void unexpectedRuntimeExceptionIsUncertainWithoutLeakingItsMessage(CapturedOutput output) {
        PaymentApprovalResult result = client().approve(new PaymentApprovalCommand(PAYMENT_KEY, "bad\norder", 5_000));
        assertThat(result).isInstanceOf(PaymentApprovalResult.Uncertain.class);
        assertThat(output).contains("java.lang.IllegalArgumentException").doesNotContain("bad\norder");
    }

    @Test
    void connectionClosedBeforeTheResponseIsUncertain() {
        responder = HttpExchange::close;
        assertUncertainOnce();
    }

    @Test
    void connectionRefusedIsUncertain() throws IOException {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }
        TossPaymentsClient client = client(URI.create("http://127.0.0.1:" + closedPort), LONG, LONG);
        assertThat(client.approve(COMMAND)).isInstanceOf(PaymentApprovalResult.Uncertain.class);
        assertThat(client.findPayment(PAYMENT_KEY)).isInstanceOf(PaymentLookupResult.Unavailable.class);
    }

    // --- 조회 ---

    @ParameterizedTest
    @ValueSource(strings = {"READY", "IN_PROGRESS", "WAITING_FOR_DEPOSIT", "DONE", "CANCELED", "PARTIAL_CANCELED",
            "ABORTED", "EXPIRED"})
    void lookupReturnsEveryDocumentedStatus(String status) {
        json(200, payment(status));
        assertThat(client().findPayment(PAYMENT_KEY)).isEqualTo(new PaymentLookupResult.Found(
                new GatewayPayment(PAYMENT_KEY, ORDER_ID, GatewayPaymentStatus.valueOf(status), 5_000, "KRW", null,
                        null, false)));
        Request request = requests.get(0);
        assertThat(request.method()).isEqualTo("GET");
        assertThat(request.path()).isEqualTo("/v1/payments/" + PAYMENT_KEY);
        assertThat(request.headers().getFirst("Authorization")).isEqualTo("Basic " + BASIC);
    }

    @Test
    void lookupKeepsThePaymentKeyInOnePathSegment() {
        json(200, payment("DONE"));
        client().findPayment("orders/../x?y");
        assertThat(requests.get(0).path()).isEqualTo("/v1/payments/orders%2F..%2Fx%3Fy");
    }

    @ParameterizedTest
    @CsvSource({"404,NOT_FOUND_PAYMENT", "404,NOT_FOUND", "401,UNAUTHORIZED_KEY", "403,REJECT_CARD_COMPANY"})
    void failedLookupIsUncertain(int status, String code) {
        json(status, error(code));
        assertThat(client().findPayment(PAYMENT_KEY)).isInstanceOf(PaymentLookupResult.Uncertain.class);
        assertThat(requests).hasSize(1);
    }

    @Test
    void lookupWithUnknownStatusIsUncertain() {
        json(200, payment("SOMETHING_NEW"));
        assertThat(client().findPayment(PAYMENT_KEY)).isInstanceOf(PaymentLookupResult.Uncertain.class);
    }

    /** PG 장애는 결제마다의 불확실과 구분한다. 대사가 이 결과로 그 주기의 조회를 멈춘다(DN-D031 (3)). */
    @ParameterizedTest
    @CsvSource({"500,FAILED_PAYMENT_INTERNAL_SYSTEM_PROCESSING", "502,UNKNOWN", "503,UNKNOWN", "429,TOO_MANY_REQUESTS",
            "403,FORBIDDEN_CONSECUTIVE_REQUEST"})
    void lookupDuringAnOutageIsUnavailable(int status, String code) { // DN-T051
        json(status, error(code));
        assertThat(client().findPayment(PAYMENT_KEY)).isInstanceOf(PaymentLookupResult.Unavailable.class);
        assertThat(requests).hasSize(1);
    }

    /** 앞단 게이트웨이의 오류 본문은 Toss 형식이 아닐 수 있다. 본문과 관계없이 HTTP 상태로 장애를 판정한다. */
    @ParameterizedTest
    @ValueSource(strings = {"{\"status\":503,\"error\":\"Service Unavailable\"}", "{\"code\":", ""})
    void anOutageWithAnUnreadableBodyIsUnavailable(String body) { // DN-T051
        for (int status : new int[] {503, 429}) {
            json(status, body);
            assertThat(client().findPayment(PAYMENT_KEY)).isInstanceOf(PaymentLookupResult.Unavailable.class);
        }
    }

    @Test
    void unreadableLookupBodyIsUncertain() {
        json(200, "{\"paymentKey\":");
        assertThat(client().findPayment(PAYMENT_KEY)).isInstanceOf(PaymentLookupResult.Uncertain.class);
    }

    // --- 취소 판정 근거(DN-D034~DN-D036) ---

    private GatewayPayment lookedUp(String evidence) {
        json(200, payment("CANCELED").replace("\"currency\"", evidence + ",\"currency\""));
        return ((PaymentLookupResult.Found) client().findPayment(PAYMENT_KEY)).payment();
    }

    @Test
    void lookupReadsTheCancellationEvidence() { // DN-T018
        GatewayPayment payment = lookedUp(
                "\"balanceAmount\":0,\"approvedAt\":\"2026-12-24T17:19:05+09:00\",\"method\":\"카드\"");
        assertThat(payment.balanceAmount()).isZero();
        assertThat(payment.approvedAt()).isEqualTo(Instant.parse("2026-12-24T08:19:05Z"));
        assertThat(payment.immediateMethod()).isTrue();
    }

    @ParameterizedTest
    @CsvSource({"카드,true", "간편결제,true", "휴대폰,true", "계좌이체,true", "문화상품권,true", "도서문화상품권,true",
            "게임문화상품권,true", "가상계좌,false", "PayPal,false", "CARD,false"})
    void onlyDocumentedImmediateMethodsAreRecognized(String method, boolean immediate) { // DN-T018
        assertThat(lookedUp("\"method\":\"" + method + "\"").immediateMethod()).isEqualTo(immediate);
    }

    /** 근거 필드를 읽지 못해도 결제 자체의 판정(필수 필드)은 그대로다. 근거가 없는 것으로만 본다. */
    @ParameterizedTest
    @ValueSource(strings = {"\"x\":1", "\"balanceAmount\":null,\"approvedAt\":null,\"method\":null",
            "\"balanceAmount\":0.5,\"approvedAt\":\"yesterday\",\"method\":\"\""})
    void missingOrMalformedEvidenceIsNoEvidence(String evidence) { // DN-T018, DN-T046
        GatewayPayment payment = lookedUp(evidence);
        assertThat(payment.status()).isEqualTo(GatewayPaymentStatus.CANCELED);
        assertThat(payment.balanceAmount()).isNull();
        assertThat(payment.approvedAt()).isNull();
        assertThat(payment.immediateMethod()).isFalse();
    }

    @Test
    void maxApprovalTimeIsTheSumOfTheConfiguredTimeouts() { // DN-T051
        assertThat(client(Duration.ofSeconds(60), LONG).maxApprovalTime()).isEqualTo(Duration.ofSeconds(62));
    }

    // --- 키 비노출(DN-D019 (3)) ---

    /**
     * Spring의 원문 로그까지 모두 켠 상태에서 성공·거절·불확실·연결 실패를 거쳐도 키가 남지 않는다. 같은 JVM에서 Spring Boot가 먼저 뜬 적이
     * 있으면 JDK 로그가 SLF4J로 들어와 이 테스트에도 찍힌다. JDK HttpClient 내부 로거(운영 {@code application.yml}에서 끈다)와 대역 서버의
     * 로거는 이 클라이언트가 남기는 로그가 아니므로 끄고 본다.
     */
    @Test
    void keysAreNotLoggedEvenAtTraceLevel(CapturedOutput output) throws IOException {
        Logger root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        Logger jdkClient = (Logger) LoggerFactory.getLogger("jdk.internal.httpclient");
        Logger stubServer = (Logger) LoggerFactory.getLogger("com.sun.net.httpserver");
        Level rootBefore = root.getLevel();
        Level jdkClientBefore = jdkClient.getLevel();
        Level stubServerBefore = stubServer.getLevel();
        try {
            jdkClient.setLevel(Level.OFF);
            stubServer.setLevel(Level.OFF);
            root.setLevel(Level.TRACE);
            json(200, payment("DONE"));
            client().approve(COMMAND);
            client().findPayment(PAYMENT_KEY);
            json(403, error("REJECT_CARD_COMPANY"));
            client().approve(COMMAND);
            json(401, "{\"code\":\"UNAUTHORIZED_KEY\",\"message\":\"" + SECRET + " " + PAYMENT_KEY + "\"}");
            client().approve(COMMAND);
            client().findPayment(PAYMENT_KEY);
            json(400, error(SECRET + " " + PAYMENT_KEY));
            client().approve(COMMAND);
            json(200, "{\"paymentKey\":\"" + PAYMENT_KEY + "\",\"status\":\"" + SECRET + "\"}");
            client().approve(COMMAND);
            json(200, "broken " + PAYMENT_KEY);
            client().approve(COMMAND);
            connectionRefusedIsUncertain();
        } finally {
            root.setLevel(rootBefore);
            jdkClient.setLevel(jdkClientBefore);
            stubServer.setLevel(stubServerBefore);
        }
        assertThat(output).contains("UNAUTHORIZED_KEY");
        assertThat(output).doesNotContain(SECRET).doesNotContain(BASIC).doesNotContain(PAYMENT_KEY);
    }

    @Test
    void resultsAndCommandsDoNotPrintThePaymentKey() {
        json(200, payment("DONE"));
        assertThat(COMMAND.toString()).doesNotContain(PAYMENT_KEY).contains(ORDER_ID);
        assertThat(client().approve(COMMAND).toString()).doesNotContain(PAYMENT_KEY).contains("DONE");
        json(400, error(SECRET + " " + PAYMENT_KEY));
        assertThat(client().approve(COMMAND).toString()).doesNotContain(PAYMENT_KEY).doesNotContain(SECRET);
    }

    // --- 도우미 ---

    private void assertUncertainOnce() {
        assertThat(client().approve(COMMAND)).isInstanceOf(PaymentApprovalResult.Uncertain.class);
        assertThat(requests).hasSize(1);
    }

    private void assertShortTimeoutUncertain() {
        assertThat(client(SHORT, LONG).approve(COMMAND)).isInstanceOf(PaymentApprovalResult.Uncertain.class);
        assertThat(requests).hasSize(1);
    }

    private TossPaymentsClient client() {
        return client(LONG, LONG);
    }

    private TossPaymentsClient client(Duration confirm, Duration lookup) {
        return client(URI.create("http://127.0.0.1:" + server.getAddress().getPort()), confirm, lookup);
    }

    private static TossPaymentsClient client(URI baseUrl, Duration confirm, Duration lookup) {
        return new TossPaymentsClient(new TossPaymentsProperties(SECRET, baseUrl, Duration.ofSeconds(2), confirm, lookup));
    }

    private void json(int status, String body) {
        responder = exchange -> write(exchange, status, "application/json", body);
    }

    private static byte[] gzip(String body) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(out)) {
            gzip.write(body.getBytes(StandardCharsets.UTF_8));
        }
        return out.toByteArray();
    }

    private static void write(HttpExchange exchange, int status, String contentType, String body) throws IOException {
        write(exchange, status, contentType, body.getBytes(StandardCharsets.UTF_8));
    }

    private static void write(HttpExchange exchange, int status, String contentType, byte[] bytes) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", contentType);
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    /** 헤더와 본문 앞부분만 보낸다. */
    private static OutputStream startBody(HttpExchange exchange) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, 0);
        OutputStream body = exchange.getResponseBody();
        body.write("{\"paymentKey\":".getBytes(StandardCharsets.UTF_8));
        body.flush();
        return body;
    }

    private static String payment(String status) {
        return "{\"version\":\"2024-06-01\",\"paymentKey\":\"" + PAYMENT_KEY + "\",\"orderId\":\"" + ORDER_ID
                + "\",\"status\":\"" + status + "\",\"totalAmount\":5000,\"currency\":\"KRW\",\"card\":{\"number\":\"x\"}}";
    }

    private static String error(String code) {
        return "{\"code\":\"" + code + "\",\"message\":\"문구\"}";
    }

    private static String nestedError(String code) {
        return "{\"version\":\"2024-06-01\",\"traceId\":\"t\",\"error\":{\"code\":\"" + code + "\",\"message\":\"문구\"}}";
    }
}
