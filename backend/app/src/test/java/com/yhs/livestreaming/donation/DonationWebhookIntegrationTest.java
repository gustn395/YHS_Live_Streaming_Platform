package com.yhs.livestreaming.donation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.yhs.livestreaming.donation.app.DonationReconciliationService;
import com.yhs.livestreaming.donation.app.GatewayPayment;
import com.yhs.livestreaming.donation.app.GatewayPaymentStatus;
import com.yhs.livestreaming.donation.app.PaymentLookupResult;
import jakarta.servlet.http.Cookie;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import testsupport.AppIntegrationTest;

/**
 * DN-T030·T031·T061·T062: Toss Webhook 수신(DN-D054). 실제 보안 체인·PostgreSQL을 쓰고 결제 조회만 대역이다. 본문 상한은 실제 HTTP 서버로
 * 확인한다. 예약의 조회와 종료는 donation 모듈의 {@code DonationLookupRequestPersistenceTest}가 본다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@AppIntegrationTest
@Import(DonationConfirmIntegrationTest.StubGatewayConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class DonationWebhookIntegrationTest {

    private static final String PATH = "/api/v1/donations/webhooks/toss";
    private static final int LIMIT = 64 * 1024;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private StubPaymentGateway gateway;

    @Autowired
    private DonationReconciliationService reconciliation;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Value("${local.server.port}")
    private int port;

    private DonationFixtures fixtures;
    private long donor;
    private long owner;
    private long broadcast;

    @BeforeEach
    void setUp() {
        gateway.reset();
        fixtures = new DonationFixtures(jdbc);
        donor = fixtures.member("ACTIVE");
        owner = fixtures.member("ACTIVE");
        broadcast = fixtures.broadcast(owner, "LIVE");
    }

    @AfterEach
    void cleanUp() {
        fixtures.cleanUp();
    }

    private record Order(UUID id, String key) {
    }

    /** 정기 조회가 내일인 주문. COMPLETED면 후원도 있다. */
    private Order order(String status) {
        UUID id = fixtures.order(donor, owner, broadcast, UUID.randomUUID(), status);
        String key = "tgen_" + UUID.randomUUID();
        jdbc.update("UPDATE donation_orders SET payment_key = ? WHERE order_id = ?", key, id);
        if (status.equals("UNKNOWN") || status.equals("COMPLETED")) {
            jdbc.update("UPDATE donation_orders SET next_lookup_at = now() + interval '1 day' WHERE order_id = ?", id);
        }
        if (status.equals("COMPLETED")) {
            jdbc.update("INSERT INTO donations (order_id, broadcast_id, donor_id, recipient_id, amount, completed_at) "
                    + "SELECT id, broadcast_id, donor_id, recipient_id, amount, now() FROM donation_orders "
                    + "WHERE order_id = ?", id);
        }
        return new Order(id, key);
    }

    /** Toss가 보내는 모양. 쓰지 않는 필드와 개인정보도 들어 있다. */
    private static String body(Object orderId, String paymentKey, String status) {
        return """
                {"eventType":"PAYMENT_STATUS_CHANGED","createdAt":"2026-12-25T00:00:00.000000","data":{"mId":"tvivarepublica",
                "orderId":"%s","paymentKey":"%s","status":"%s","card":{"number":"12345678****000*"},"cancels":null,
                "customerMobilePhone":"01012341234","totalAmount":5000}}""".formatted(orderId, paymentKey, status);
    }

    private static String body(Order order, String status) {
        return body(order.id(), order.key(), status);
    }

    private MockHttpServletResponse send(String body) throws Exception {
        return mockMvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse();
    }

    private void assertEmpty(MockHttpServletResponse response, int status) throws Exception {
        assertThat(response.getStatus()).isEqualTo(status);
        assertThat(response.getContentAsString()).isEmpty();
    }

    private boolean requested(Order order) {
        return fixtures.row(order.id()).get("webhook_first_received_at") != null;
    }

    private static Map<String, List<Object>> visible(MockHttpServletResponse response) throws Exception {
        Map<String, List<Object>> all = new TreeMap<>();
        response.getHeaderNames().forEach(name -> all.put(name, List.copyOf(response.getHeaderValues(name))));
        all.put("status", List.of(response.getStatus()));
        all.put("body", List.of(response.getContentAsString()));
        return all;
    }

    @Test
    void everyWellFormedNoticeGetsTheSameAnswer() throws Exception { // DN-T061
        Order completed = order("COMPLETED");
        Order unknown = order("UNKNOWN");
        Map<String, List<Object>> stored = visible(send(body(completed, "CANCELED")));

        assertThat(stored).containsEntry("status", List.of(200)).containsEntry("body", List.of(""))
                .doesNotContainKey("Set-Cookie");
        assertThat(visible(send(body(unknown, "DONE")))).isEqualTo(stored);
        assertThat(requested(completed)).isTrue();
        assertThat(requested(unknown)).isTrue();

        Order done = order("COMPLETED");
        for (String ignored : List.of(body(done, "DONE"), body(order("APPROVING"), "DONE"), body(order("REFUNDED"), "CANCELED"),
                body(done.id(), "tgen_wrong", "CANCELED"), body(UUID.randomUUID(), done.key(), "CANCELED"),
                body("MC4wNjY3NDk2", "a4CWyWY5m89PNh7xJwhk1", "CANCELED"), body(done.id(), "\\u0000", "CANCELED"),
                "{\"eventType\":\"CANCEL_STATUS_CHANGED\"}", "{\"eventType\":\"DEPOSIT_CALLBACK\",\"data\":7}")) {
            assertThat(visible(send(ignored))).as(ignored).isEqualTo(stored);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM donation_orders WHERE webhook_receipt_no > 0", Integer.class))
                .isEqualTo(2);
    }

    static Stream<String> malformed() {
        String valid = body(UUID.randomUUID(), "tgen_secret", "CANCELED");
        return Stream.of("", "not json", "[]", "null", "{}", "{\"data\":{}}", "{\"eventType\":7}", "{\"eventType\":\" \"}",
                "{\"eventType\":\"PAYMENT_STATUS_CHANGED\"}", "{\"eventType\":\"PAYMENT_STATUS_CHANGED\",\"data\":\"x\"}",
                valid.replace("\"orderId\"", "\"x\""), valid.replace("\"tgen_secret\"", "null"),
                valid.replace("\"tgen_secret\"", "123"), valid.replace("\"CANCELED\"", "\"\""),
                valid.replace("\"status\"", "\"x\""), valid.substring(0, valid.length() - 1), valid + "x",
                "{\"a\":".repeat(10_000));
    }

    @ParameterizedTest
    @MethodSource("malformed")
    void malformedBodiesAreRejectedWithoutDetails(String body, CapturedOutput output) throws Exception { // DN-T061
        assertEmpty(send(body), 400);
        assertThat(output).doesNotContain("tgen_secret").doesNotContain("01012341234");
    }

    /** 쓰지 않는 필드가 깨졌어도 예약하지 않는다. 올바른 한글과 이모지는 받는다. */
    @Test
    void onlyValidUtf8IsAccepted() throws Exception { // DN-T061
        Order broken = order("COMPLETED");
        Order fine = order("COMPLETED");
        String text = "{\"메모\":\"치킨 👍🏽\",";
        byte[] valid = (text + body(fine, "CANCELED").substring(1)).getBytes(StandardCharsets.UTF_8);
        byte[] invalid = (text + body(broken, "CANCELED").substring(1)).getBytes(StandardCharsets.UTF_8);
        invalid[text.getBytes(StandardCharsets.UTF_8).length - 3] = 'x'; // 이모지의 마지막 바이트

        assertEmpty(mockMvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(invalid)).andReturn()
                .getResponse(), 400);
        assertEmpty(mockMvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(valid)).andReturn()
                .getResponse(), 200);

        assertThat(requested(broken)).isFalse();
        assertThat(requested(fine)).isTrue();
    }

    /** 저장하지 못했으면 200을 보내지 않아 Toss가 다시 보내게 한다. */
    @ParameterizedTest
    @CsvSource({"BEFORE UPDATE, ''", "AFTER UPDATE, DEFERRABLE INITIALLY DEFERRED"})
    void aNoticeThatIsNotCommittedIsNotAcknowledged(String when, String deferred, CapturedOutput output) throws Exception {
        Order order = order("COMPLETED"); // DN-T061
        jdbc.execute("CREATE FUNCTION test_reject() RETURNS trigger LANGUAGE plpgsql AS "
                + "$$ BEGIN RAISE EXCEPTION '%', CASE WHEN TG_WHEN = 'BEFORE' THEN NEW.payment_key ELSE 'no' END; END $$");
        jdbc.execute("CREATE " + (deferred.isEmpty() ? "" : "CONSTRAINT ") + "TRIGGER test_reject " + when
                + " ON donation_orders " + deferred + " FOR EACH ROW EXECUTE FUNCTION test_reject()");
        try {
            assertEmpty(send(body(order, "CANCELED")), 503);
        } finally {
            jdbc.execute("DROP TRIGGER test_reject ON donation_orders");
            jdbc.execute("DROP FUNCTION test_reject()");
        }

        assertThat(requested(order)).isFalse();
        assertThat(output).contains("Webhook").doesNotContain(order.key()).doesNotContain("01012341234");
    }

    /** 다른 트랜잭션이 주문을 오래 잡고 있어도 Toss의 응답 제한(10초) 안에 답한다. */
    @Test
    void aNoticeDoesNotWaitForeverForTheOrder() throws Exception { // DN-T061
        Order order = order("COMPLETED");
        long[] seconds = new long[1];
        MockHttpServletResponse[] response = new MockHttpServletResponse[1];
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbc.queryForList("SELECT id FROM donation_orders WHERE order_id = ? FOR UPDATE", order.id());
            Thread sender = new Thread(() -> {
                long start = System.nanoTime();
                try {
                    response[0] = send(body(order, "CANCELED"));
                } catch (Exception ex) {
                    throw new IllegalStateException(ex);
                }
                seconds[0] = (System.nanoTime() - start) / 1_000_000_000;
            });
            sender.start();
            try {
                sender.join(20_000);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        });

        assertEmpty(response[0], 503);
        assertThat(seconds[0]).isBetween(4L, 9L);
    }

    @Test
    void successfulNoticesAreNotLogged(CapturedOutput output) throws Exception { // DN-T061
        Order order = order("COMPLETED");

        send(body(order, "CANCELED"));

        assertThat(output).doesNotContain(order.key()).doesNotContain("01012341234").doesNotContain("12345678****000*");
    }

    /** 위조하거나 순서가 바뀐 알림을 몇 번 보내도 PG 조회 결과만 반영된다. */
    @Test
    void forgedRepeatedAndReorderedNoticesEndInTheGatewayState() throws Exception { // DN-T030
        Order alive = order("COMPLETED");
        Order canceled = order("COMPLETED");
        gateway.lookup = key -> new PaymentLookupResult.Found(key.equals(alive.key())
                ? new GatewayPayment(key, alive.id().toString(), GatewayPaymentStatus.DONE, 5_000, "KRW", 5_000L, Instant.now(), true)
                : new GatewayPayment(key, canceled.id().toString(), GatewayPaymentStatus.CANCELED, 5_000, "KRW", 0L, Instant.now(), true));
        for (String status : List.of("CANCELED", "PARTIAL_CANCELED", "DONE", "CANCELED", "READY")) {
            send(body(alive, status));
            send(body(canceled, status));
        }
        assertThat(gateway.lookups).as("요청 안에서는 PG를 부르지 않는다").isEmpty();
        assertThat(fixtures.row(canceled.id())).containsEntry("status", "COMPLETED");

        reconciliation.reconcile();

        assertThat(gateway.lookups).containsExactlyInAnyOrder(alive.key(), canceled.key());
        assertThat(fixtures.row(alive.id())).containsEntry("status", "COMPLETED");
        assertThat(fixtures.row(canceled.id())).containsEntry("status", "REFUNDED");
        send(body(canceled, "DONE"));
        reconciliation.reconcile();
        assertThat(gateway.lookups).hasSize(2);
    }

    // ---- 보안 체인(DN-T031) ----

    @Test
    void loginStateIsIrrelevant() throws Exception {
        Order order = order("COMPLETED");

        MockHttpServletResponse response = mockMvc.perform(post(PATH).content(body(order, "CANCELED"))
                .cookie(new Cookie("ACCESS_TOKEN", "broken"), new Cookie("XSRF-TOKEN", "x"))
                .header("Origin", "https://attacker.example")).andReturn().getResponse();

        assertEmpty(response, 200);
        assertThat(response.getCookies()).isEmpty();
        assertThat(requested(order)).isTrue();
    }

    @Test
    void onlyThePostIsOpen() throws Exception {
        mockMvc.perform(get(PATH)).andExpect(status().isUnauthorized());
        for (String path : List.of(PATH + "/", PATH + "/x", "/api/v1/donations/webhooks", "/api/v1/donations/webhooks/other",
                "/api/v1/donations/orders", "/api/v1/donations/orders/" + UUID.randomUUID() + "/confirm")) {
            mockMvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("AUTH_CSRF_INVALID"));
        }
        mockMvc.perform(put(PATH)).andExpect(status().isForbidden());
        mockMvc.perform(delete(PATH)).andExpect(status().isForbidden());
    }

    // ---- 본문 상한(DN-T062) ----

    /** multipart는 Controller보다 먼저 해석돼, 막지 않으면 64KB 상한과 응답·로그 규칙이 적용되지 않는다. */
    @ParameterizedTest
    @ValueSource(strings = {"multipart/form-data", "multipart/form-data; boundary=b", "Multipart/Mixed; boundary=b",
            "application/x-www-form-urlencoded"})
    void otherBodyFormatsAreMalformed(String contentType, CapturedOutput output) throws Exception { // DN-T061, DN-T062
        String part = "--b\r\nContent-Disposition: form-data; name=\"x\"\r\n\r\ntgen_secret\r\n--b--\r\n";
        HttpResponse<String> response = HttpClient.newHttpClient().send(HttpRequest.newBuilder(
                        URI.create("http://localhost:" + port + PATH)).header("Content-Type", contentType)
                .POST(HttpRequest.BodyPublishers.ofString(part)).build(), HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).isEmpty();
        assertThat(output).doesNotContain("MultipartException").doesNotContain("tgen_secret");
    }

    private static byte[] sized(Order order, int bytes) {
        String notice = body(order, "CANCELED");
        String padded = notice.substring(0, notice.length() - 1) + ",\"pad\":\"";
        return (padded + "a".repeat(bytes - padded.length() - 2) + "\"}").getBytes(StandardCharsets.UTF_8);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void theLimitIsMeasuredOnTheReceivedBody(boolean chunked) throws Exception { // DN-T062
        HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
        for (int size : new int[] {LIMIT, LIMIT + 1, 10 * LIMIT}) {
            Order order = order("COMPLETED");
            byte[] body = sized(order, size);
            assertThat(body).hasSize(size);
            HttpResponse<String> response = client.send(HttpRequest.newBuilder(
                            URI.create("http://localhost:" + port + PATH)).header("Content-Type", "application/json")
                    .POST(chunked ? HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(body))
                            : HttpRequest.BodyPublishers.ofByteArray(body)).build(),
                    HttpResponse.BodyHandlers.ofString());

            assertThat(response.statusCode()).as("%d바이트", size).isEqualTo(size == LIMIT ? 200 : 400);
            assertThat(response.body()).isEmpty();
            assertThat(requested(order)).isEqualTo(size == LIMIT);
        }
    }
}
