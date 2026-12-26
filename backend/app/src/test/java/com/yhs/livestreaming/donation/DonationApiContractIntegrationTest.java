package com.yhs.livestreaming.donation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static testsupport.TestAuthentications.member;

import com.jayway.jsonpath.JsonPath;
import com.yhs.livestreaming.donation.app.PaymentApprovalResult;
import com.yhs.livestreaming.donation.domain.DonationOrderStatus;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import testsupport.AppIntegrationTest;
import testsupport.RealCsrf;

/**
 * DN-T032·T034: 실제 응답이 OpenAPI 문서와 맞는지와 API별 공개 금지 필드(DN-D064). 문서의 상태 코드 가운데 500과 로그인 세션 저장소 장애 503은 비교하지
 * 않는다({@link #EXCLUDED}). 설명·보안 요구사항은 {@link DonationOpenApiIntegrationTest}가 본다.
 */
@SpringBootTest(properties = "springdoc.api-docs.enabled=true")
@AutoConfigureMockMvc
@AppIntegrationTest
@Import(DonationConfirmIntegrationTest.StubGatewayConfiguration.class)
class DonationApiContractIntegrationTest {

    private static final String CREATE = "/api/v1/donations/orders";
    private static final String READ = "/api/v1/donations/orders/{orderId}";
    private static final String CANCEL = "/api/v1/donations/orders/{orderId}/cancel";
    private static final String CONFIRM = "/api/v1/donations/orders/{orderId}/confirm";
    private static final String LIST = "/api/v1/broadcasts/{broadcastId}/donations";
    private static final String SUMMARY = "/api/v1/broadcasts/{broadcastId}/donations/summary";
    /** 장애를 주입해야 나오는 응답. 503은 로그인 세션 저장소 장애뿐인 API만 뺀다. */
    private static final Set<String> EXCLUDED = Set.of("POST " + CREATE + " 500", "GET " + READ + " 500",
            "GET " + READ + " 503", "POST " + CANCEL + " 500", "POST " + CANCEL + " 503", "POST " + CONFIRM + " 500",
            "POST " + CONFIRM + " 503", "GET " + LIST + " 500", "GET " + SUMMARY + " 500");
    private static final String SECRET_KEY = "test_gsk_fake0000000000000000test";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private StubPaymentGateway gateway;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private final String key = "tgen_" + UUID.randomUUID();
    private OpenApiResponseCheck contract;
    private DonationFixtures fixtures;
    private String csrf;
    private long donor;
    private long owner;
    private long broadcast;

    @BeforeEach
    void setUp() throws Exception {
        gateway.reset();
        contract = new OpenApiResponseCheck(mockMvc.perform(get("/v3/api-docs")).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8));
        fixtures = new DonationFixtures(jdbc);
        csrf = RealCsrf.issue(mockMvc);
        donor = fixtures.member("ACTIVE");
        owner = fixtures.member("ACTIVE");
        broadcast = fixtures.broadcast(owner, "LIVE");
    }

    @AfterEach
    void cleanUp() {
        fixtures.cleanUp();
    }

    private UUID order(String status) {
        return fixtures.order(donor, owner, broadcast, UUID.randomUUID(), status);
    }

    private RequestPostProcessor asDonor() {
        return request -> RealCsrf.token(csrf).postProcessRequest(member(donor).postProcessRequest(request));
    }

    /** 응답을 문서와 비교하고, 어느 API에서도 나오면 안 되는 값이 없는지 본다. @return 본문 */
    private String check(int status, String method, String path, MockHttpServletResponse response) throws Exception {
        String body = response.getContentAsString(StandardCharsets.UTF_8);
        assertThat(response.getStatus()).as("%s %s: %s", method, path, body).isEqualTo(status);
        contract.verify(method, path, response);
        assertThat(body).doesNotContain(key, SECRET_KEY, "REJECT_CARD_COMPANY");
        return body;
    }

    private MockHttpServletResponse perform(MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request).andReturn().getResponse();
    }

    private static MockHttpServletRequestBuilder postJson(String path, Object id, String body) {
        return post(path.replace("{orderId}", id.toString())).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private String createBody(long broadcastId, Object amount, String message, UUID requestId) {
        return "{\"broadcastId\":" + broadcastId + ",\"amount\":" + amount + ",\"message\":" + message
                + ",\"clientRequestId\":\"" + requestId + "\",\"expectedMemberId\":" + donor + "}";
    }

    private String create(int status, String body) throws Exception {
        return check(status, "POST", CREATE, perform(postJson(CREATE, "", body).with(asDonor())));
    }

    private String confirm(int status, UUID orderId, String body) throws Exception {
        return check(status, "POST", CONFIRM, perform(postJson(CONFIRM, orderId, body).with(asDonor())));
    }

    private String paymentOf(Object amount) {
        return "{\"paymentKey\":\"" + key + "\",\"amount\":" + amount + "}";
    }

    /** 문서의 상태 코드를 빠짐없이 비교했다. 빼기로 한 것은 {@link #EXCLUDED}뿐이다. */
    private void assertAllChecked(String method, String path) {
        Set<String> expected = new TreeSet<>(contract.documented(method, path));
        expected.removeAll(EXCLUDED);
        assertThat(contract.seen()).containsExactlyInAnyOrderElementsOf(expected);
    }

    @Test
    void createMatchesTheDocument() throws Exception {
        UUID requestId = UUID.randomUUID();
        String created = create(201, createBody(broadcast, 5_000, "\"응원\"", requestId));
        assertThat(JsonPath.<String>read(created, "$.orderId")).as("주문한 본인에게는 주문 ID를 준다").isNotBlank();
        create(200, createBody(broadcast, 5_000, "\"응원\"", requestId));
        create(201, createBody(broadcast, 5_000, "null", UUID.randomUUID()));
        create(409, createBody(broadcast, 6_000, "\"응원\"", requestId));
        create(400, createBody(broadcast, 1, "null", UUID.randomUUID()));
        create(400, "{");
        create(404, createBody(Long.MAX_VALUE, 5_000, "null", UUID.randomUUID()));
        create(409, createBody(fixtures.broadcast(owner, "ENDED"), 5_000, "null", UUID.randomUUID()));
        check(401, "POST", CREATE, perform(postJson(CREATE, "", "{}").with(RealCsrf.token(csrf))));
        check(403, "POST", CREATE, perform(postJson(CREATE, "", "{}").with(member(donor))));
        String rate = "donation:order-rate:" + donor;
        redis.opsForValue().set(rate, "1000", Duration.ofMinutes(5));
        create(429, createBody(broadcast, 5_000, "null", UUID.randomUUID()));
        redis.delete(rate);
        redis.opsForHash().put(rate, "broken", "1"); // 읽을 수 없는 값이라 요청 제한을 판정하지 못한다
        create(503, createBody(broadcast, 5_000, "null", UUID.randomUUID()));
        redis.delete(rate);

        assertAllChecked("POST", CREATE);
    }

    @Test
    void readMatchesTheDocumentInEveryStatus() throws Exception {
        for (DonationOrderStatus status : DonationOrderStatus.values()) {
            UUID id = order(status.name());
            jdbc.update("UPDATE donation_orders SET message = ?, payment_key = ? WHERE order_id = ?",
                    status == DonationOrderStatus.FAILED ? null : "응원", key + status, id);
            String body = check(200, "GET", READ, perform(get(READ, id).with(member(donor))));
            assertThat(JsonPath.<String>read(body, "$.status")).isEqualTo(status.name());
        }
        check(401, "GET", READ, perform(get(READ, UUID.randomUUID())));
        check(404, "GET", READ, perform(get(READ, UUID.randomUUID()).with(member(donor))));

        assertAllChecked("GET", READ);
    }

    @Test
    void cancelMatchesTheDocument() throws Exception {
        check(200, "POST", CANCEL, perform(post(CANCEL, order("PENDING")).with(asDonor())));
        check(401, "POST", CANCEL, perform(post(CANCEL, order("PENDING")).with(RealCsrf.token(csrf))));
        check(403, "POST", CANCEL, perform(post(CANCEL, order("PENDING")).with(member(donor))));
        check(404, "POST", CANCEL, perform(post(CANCEL, UUID.randomUUID()).with(asDonor())));
        check(409, "POST", CANCEL, perform(post(CANCEL, order("COMPLETED")).with(asDonor())));

        assertAllChecked("POST", CANCEL);
    }

    @Test
    void confirmMatchesTheDocument() throws Exception {
        UUID paid = order("PENDING");
        confirm(200, paid, paymentOf(5_000));
        confirm(409, order("PENDING"), paymentOf(5_000)); // 다른 주문에 쓴 paymentKey
        confirm(409, order("PENDING"), paymentOf(1));
        confirm(409, order("CANCELED"), paymentOf(5_000));
        confirm(400, order("PENDING"), "{}");
        confirm(400, order("PENDING"), paymentOf("\"5000\""));
        confirm(404, UUID.randomUUID(), paymentOf(5_000));
        check(401, "POST", CONFIRM, perform(postJson(CONFIRM, paid, paymentOf(5_000)).with(RealCsrf.token(csrf))));
        check(403, "POST", CONFIRM, perform(postJson(CONFIRM, paid, paymentOf(5_000)).with(member(donor))));
        gateway.behavior = command -> new PaymentApprovalResult.Rejected("REJECT_CARD_COMPANY");
        confirm(409, order("PENDING"), "{\"paymentKey\":\"" + key + "-rejected\",\"amount\":5000}");
        gateway.behavior = command -> new PaymentApprovalResult.Uncertain("timeout");
        confirm(202, order("PENDING"), "{\"paymentKey\":\"" + key + "-uncertain\",\"amount\":5000}");

        assertAllChecked("POST", CONFIRM);
    }

    private UUID donate(String message) throws Exception {
        UUID id = order("PENDING");
        jdbc.update("UPDATE donation_orders SET message = ? WHERE order_id = ?", message, id);
        assertThat(perform(postJson(CONFIRM, id, "{\"paymentKey\":\"" + key + id + "\",\"amount\":5000}").with(asDonor()))
                .getStatus()).isEqualTo(200);
        return id;
    }

    /** 공개 응답에는 회원과 주문을 가리키는 필드가 없다. 문서에 함께 추가돼도 여기서 드러난다. */
    private static void assertPublic(String body, List<UUID> orders) {
        assertThat(JsonPath.<List<Object>>read(body, "$..['memberId','donorId','recipientId','orderId','paymentKey']")).isEmpty();
        assertThat(body).doesNotContain(orders.stream().map(UUID::toString).toArray(String[]::new));
    }

    @Test
    void publicListMatchesTheDocument() throws Exception {
        check(200, "GET", LIST, perform(get(LIST, broadcast)));
        List<UUID> orders = List.of(donate("응원"), donate(null));

        String all = check(200, "GET", LIST, perform(get(LIST, broadcast)));
        String page = check(200, "GET", LIST, perform(get(LIST, broadcast).param("size", "1")));
        assertThat(JsonPath.<List<Object>>read(all, "$.items")).hasSize(2);
        assertThat(JsonPath.<String>read(page, "$.nextCursor")).isNotBlank();
        assertPublic(all, orders);
        assertPublic(page, orders);
        check(400, "GET", LIST, perform(get(LIST, broadcast).param("size", "0")));
        check(404, "GET", LIST, perform(get(LIST, Long.MAX_VALUE)));

        assertAllChecked("GET", LIST);
    }

    @Test
    void publicSummaryMatchesTheDocument() throws Exception {
        check(200, "GET", SUMMARY, perform(get(SUMMARY, broadcast)));
        List<UUID> orders = List.of(donate("응원"));
        assertPublic(check(200, "GET", SUMMARY, perform(get(SUMMARY, broadcast))), orders);
        check(400, "GET", SUMMARY, perform(get("/api/v1/broadcasts/99999999999999999999/donations/summary")));
        check(404, "GET", SUMMARY, perform(get(SUMMARY, Long.MAX_VALUE)));
        check(503, "GET", SUMMARY, summaryOverTheLimit());

        assertAllChecked("GET", SUMMARY);
    }

    /** 합계 2건(기본 한도)이 테이블 잠금을 기다리는 동안 온 세 번째 요청. */
    private MockHttpServletResponse summaryOverTheLimit() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(3);
        List<Future<MockHttpServletResponse>> waiting = new ArrayList<>();
        try {
            MockHttpServletResponse rejected = new TransactionTemplate(transactionManager).execute(tx -> {
                jdbc.execute("LOCK TABLE donations IN ACCESS EXCLUSIVE MODE");
                for (int i = 0; i < 2; i++) {
                    waiting.add(pool.submit(() -> perform(get(SUMMARY, broadcast))));
                }
                Awaitility.await().atMost(Duration.ofSeconds(10)).pollInSameThread().until(() -> jdbc.queryForObject(
                        "SELECT count(*) FROM pg_locks WHERE NOT granted AND relation = 'donations'::regclass", Integer.class) == 2);
                try {
                    return pool.submit(() -> perform(get(SUMMARY, broadcast))).get(10, TimeUnit.SECONDS);
                } catch (Exception ex) {
                    throw new AssertionError(ex);
                }
            });
            for (Future<MockHttpServletResponse> done : waiting) {
                assertThat(done.get(10, TimeUnit.SECONDS).getStatus()).isEqualTo(200);
            }
            return rejected;
        } finally {
            pool.shutdownNow();
        }
    }

    /** 비교 코드가 어긋난 응답을 실제로 잡는지. 정상 응답에서 한 곳만 바꾼다. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            "hasNext":false     | "hasNext":"false"               | $.hasNext: 타입이
            "hasNext":false     | "hasNext":null                  | $.hasNext: 타입이
            "hasNext":false     | "hasNext":false,"total":1       | $: 문서에 없는 필드 total
            "nextCursor":null,  | ''                              | $: 필수 필드 없음 nextCursor
            "amount":5000       | "amount":5000.5                 | $.items[0].amount: 타입이
            "amount":5000       | "amount":5000,"donorId":1       | $.items[0]: 문서에 없는 필드 donorId
            "message":"응원",   | ''                              | $.items[0]: 필수 필드 없음 message
            "completedAt":"2    | "completedAt":"x2               | $.items[0].completedAt: date-time 형식이 아님
            """, quoteCharacter = '\'')
    void theCheckFindsADifference(String original, String changed, String expected) throws Exception {
        donate("응원");
        MockHttpServletResponse response = perform(get(LIST, broadcast));
        String body = response.getContentAsString(StandardCharsets.UTF_8);
        Map<String, Object> documented = contract.response("GET", LIST, "200");
        assertThat(contract.problems(documented, response.getContentType(), body)).isEmpty();
        assertThat(body).contains(original);

        assertThat(contract.problems(documented, response.getContentType(), body.replace(original, changed)))
                .singleElement().asString().startsWith(expected);
    }

    /** 참조 옆의 설명은 받아들이고 그 밖의 규칙은 거부한다. 참조 대상의 검사는 그대로 한다. */
    @Test
    void theCheckRejectsARuleNextToAReference() throws Exception {
        MockHttpServletResponse response = perform(get(LIST, broadcast));
        String body = response.getContentAsString(StandardCharsets.UTF_8);
        Map<String, Object> documented = contract.response("GET", LIST, "200");
        Map<String, Object> schema = JsonPath.<List<Map<String, Object>>>read(documented, "$.content.*.schema").get(0);
        assertThat(schema).containsOnlyKeys("$ref");

        schema.put("description", "설명");
        assertThat(contract.problems(documented, response.getContentType(), body)).isEmpty();

        schema.put("minProperties", 99);
        schema.put("type", "string"); // 다른 곳에서는 아는 규칙이지만 참조 옆에서는 비교하지 않는다
        assertThat(contract.problems(documented, response.getContentType(), body.replace("\"hasNext\":false", "\"hasNext\":null")))
                .hasSize(3)
                .contains("$: $ref 옆에서 비교하지 않는 규칙 minProperties", "$: $ref 옆에서 비교하지 않는 규칙 type")
                .anyMatch(problem -> problem.startsWith("$.hasNext: 타입이"));
    }

    @Test
    void theCheckFindsAnUnknownStatusValue() throws Exception {
        String body = perform(get(READ, order("PENDING")).with(member(donor))).getContentAsString(StandardCharsets.UTF_8);

        assertThat(contract.problems(contract.response("GET", READ, "200"), "application/json",
                body.replace("\"PENDING\"", "\"PAID\""))).containsExactly("$.status: 문서에 없는 값 PAID");
    }
}
