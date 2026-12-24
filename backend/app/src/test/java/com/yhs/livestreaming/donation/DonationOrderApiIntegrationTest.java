package com.yhs.livestreaming.donation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static testsupport.TestAuthentications.member;

import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import testsupport.AppIntegrationTest;
import testsupport.ExpectedMemberBodies;
import testsupport.RealCsrf;

/**
 * DN-T001~T007·T039·T041·T042: 후원 주문 REST(DN-D020~DN-D024). 실제 보안 체인·PostgreSQL·Redis를 쓴다. 테스트 메서드에 트랜잭션이 없으므로
 * 서비스 트랜잭션은 요청이 끝날 때 실제로 커밋·롤백된다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@AppIntegrationTest
class DonationOrderApiIntegrationTest {

    private static final String ORDERS = "/api/v1/donations/orders";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private StringRedisTemplate redis;

    private DonationFixtures fixtures;
    private String csrf;
    private long donor;
    private long owner;
    private long broadcast;

    @BeforeEach
    void setUp() throws Exception {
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

    /** 값은 JSON에 그대로 들어간다(문자열이면 따옴표까지 넘긴다). */
    private String json(Object broadcastId, Object amount, Object message, Object clientRequestId, Object expected) {
        return "{\"broadcastId\":" + broadcastId + ",\"amount\":" + amount + ",\"message\":" + message
                + ",\"clientRequestId\":" + clientRequestId + ",\"expectedMemberId\":" + expected + "}";
    }

    private static String quoted(Object value) {
        return "\"" + value + "\"";
    }

    private String json(Object amount, Object message) {
        return json(broadcast, amount, message, quoted(UUID.randomUUID()), donor);
    }

    private String json(UUID requestId) {
        return json(broadcast, 5000, "\"응원\"", quoted(requestId), donor);
    }

    private ResultActions create(String body) throws Exception {
        return mockMvc.perform(createRequest(body).with(member(donor)).with(RealCsrf.token(csrf)));
    }

    private static MockHttpServletRequestBuilder createRequest(String body) {
        return post(ORDERS).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private ResultActions read(Object orderId, long memberId) throws Exception {
        return mockMvc.perform(get(ORDERS + "/" + orderId).with(member(memberId)));
    }

    private ResultActions cancel(Object orderId, long memberId) throws Exception {
        return mockMvc.perform(post(ORDERS + "/" + orderId + "/cancel").with(member(memberId))
                .with(RealCsrf.token(csrf)));
    }

    private static String bodyOf(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private static UUID orderIdOf(ResultActions result) throws Exception {
        return UUID.fromString(JsonPath.read(bodyOf(result), "$.orderId"));
    }

    private static ResultActions assertProblem(ResultActions result, int status, String code) throws Exception {
        return result.andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value(code));
    }

    private void assertNotCreated(ResultActions result, int status, String code) throws Exception {
        assertProblem(result, status, code);
        assertThat(fixtures.orderCount()).isZero();
    }

    private String requestCount() {
        return redis.opsForValue().get("donation:order-rate:" + donor);
    }

    // ---- 생성 ----

    @Test
    void createsAPendingOrderForTheBroadcastOwner() throws Exception { // DN-T001
        ResultActions result = create(json(5000, "\"  응원합니다 \"")).andExpect(status().isCreated())
                .andExpect(header().doesNotExist("Location"));

        Map<String, Object> body = JsonPath.parse(bodyOf(result)).read("$");
        assertThat(body).containsOnlyKeys("orderId", "broadcastId", "amount", "message", "status", "expiresAt",
                "createdAt");
        Map<String, Object> row = fixtures.row(orderIdOf(result));
        assertThat(((Number) body.get("broadcastId")).longValue()).isEqualTo(broadcast).isEqualTo(row.get("broadcast_id"));
        assertThat(((Number) body.get("amount")).longValue()).isEqualTo(5_000).isEqualTo(row.get("amount"));
        assertThat(body.get("message")).isEqualTo("응원합니다").isEqualTo(row.get("message"));
        assertThat(body.get("status")).isEqualTo("PENDING").isEqualTo(row.get("status"));
        assertThat(row.get("donor_id")).isEqualTo(donor);
        assertThat(row.get("recipient_id")).isEqualTo(owner);
        assertThat(row.get("payment_key")).isNull();
        Instant createdAt = Instant.parse((String) body.get("createdAt"));
        Instant expiresAt = Instant.parse((String) body.get("expiresAt"));
        assertThat(createdAt).isEqualTo(stored("created_at"));
        assertThat(expiresAt).isEqualTo(stored("expires_at"));
        assertThat(Duration.between(createdAt, expiresAt)).isBetween(Duration.ofSeconds(1795), Duration.ofSeconds(1805));
    }

    private Instant stored(String column) {
        return jdbc.queryForObject("SELECT " + column + " FROM donation_orders", OffsetDateTime.class).toInstant();
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "\"\"", "\"   \"", "\"\\u00a0\"", "\"\\u200b\"", "\"\\u2028\""})
    void messageWithoutVisibleCharactersIsStoredAsNull(String message) throws Exception { // DN-T004, DN-D021 (3)
        ResultActions result = create(json(1000, message)).andExpect(status().isCreated());

        assertThat(JsonPath.<Map<String, Object>>read(bodyOf(result), "$")).containsEntry("message", null);
        assertThat(fixtures.row(orderIdOf(result)).get("message")).isNull();
    }

    @Test
    void messageFieldMayBeOmitted() throws Exception { // DN-T004
        create("{\"broadcastId\":" + broadcast + ",\"amount\":1000000,\"clientRequestId\":\"" + UUID.randomUUID()
                + "\",\"expectedMemberId\":" + donor + "}").andExpect(status().isCreated());
    }

    @Test
    void anonymousAndMissingCsrfAreRejected() throws Exception { // DN-T002
        String body = json(5000, null);
        assertNotCreated(mockMvc.perform(createRequest(body).with(RealCsrf.token(csrf))), 401, "AUTH_UNAUTHENTICATED");
        assertNotCreated(mockMvc.perform(createRequest(body).with(member(donor))), 403, "AUTH_CSRF_INVALID");
    }

    @ParameterizedTest
    @ValueSource(strings = {"READY", "INTERRUPTED", "ENDED"})
    void broadcastThatIsNotLiveIsRejected(String status) throws Exception { // DN-T003
        long other = fixtures.broadcast(owner, status);
        assertNotCreated(create(json(other, 5000, null, quoted(UUID.randomUUID()), donor)), 409,
                "DONATION_BROADCAST_NOT_LIVE");
    }

    @Test
    void missingAndDeletedBroadcastsAreTheSameNotFound() throws Exception { // DN-T003
        assertNotCreated(create(json(Long.MAX_VALUE, 5000, null, quoted(UUID.randomUUID()), donor)), 404,
                "BROADCAST_NOT_FOUND");
        long deleted = fixtures.broadcast(owner, "ENDED");
        jdbc.update("UPDATE broadcasts SET deleted_at = now() WHERE id = ?", deleted);
        assertNotCreated(create(json(deleted, 5000, null, quoted(UUID.randomUUID()), donor)), 404, "BROADCAST_NOT_FOUND");
    }

    @ParameterizedTest
    @ValueSource(strings = {"999", "1000001", "0", "-5000", "9223372036854775808", "-9223372036854775809"})
    void amountOutOfRangeIsAFieldError(String amount) throws Exception { // DN-T004
        ResultActions result = create(json(amount, null));

        assertNotCreated(result, 400, "COMMON_INVALID_INPUT");
        result.andExpect(jsonPath("$.errors.length()").value(1)).andExpect(jsonPath("$.errors[0].field").value("amount"));
        assertThat(requestCount()).as("입력 오류는 세지 않는다").isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"5000\"", "5000.0", "5000.5", "5e3", "true", "[5000]", "{}"})
    void amountThatIsNotAJsonIntegerIsABadRequest(String amount) throws Exception { // DN-T004, DN-D024 (8)
        assertNotCreated(create(json(amount, null)), 400, "COMMON_BAD_REQUEST");
    }

    @ParameterizedTest
    @ValueSource(strings = {"\\n", "secret-input\\n", "secret-input\\u0000", "secret-input\\ud800", "TOO_LONG"})
    void brokenMessageIsAFieldErrorWithoutEchoingTheInput(String message) throws Exception { // DN-T004
        ResultActions result = create(json(5000, quoted(message.equals("TOO_LONG") ? "secret-input".repeat(26) : message)));

        assertNotCreated(result, 400, "COMMON_INVALID_INPUT");
        result.andExpect(jsonPath("$.errors.length()").value(1)).andExpect(jsonPath("$.errors[0].field").value("message"));
        assertThat(bodyOf(result)).doesNotContain("secret-input").doesNotContain("입력 규칙 위반");
    }

    @ParameterizedTest
    @ValueSource(strings = {"123", "1.5", "true", "[\"응원\"]", "{}"})
    void messageThatIsNotAJsonStringIsABadRequest(String message) throws Exception { // DN-T032: 계약의 타입은 문자열 또는 null
        assertNotCreated(create(json(5000, message)), 400, "COMMON_BAD_REQUEST");
    }

    @Test
    void missingRequiredFieldsAreAllReported() throws Exception { // DN-T004
        ResultActions result = create("{\"expectedMemberId\":" + donor + "}");

        assertNotCreated(result, 400, "COMMON_INVALID_INPUT");
        assertThat(JsonPath.<java.util.List<String>>read(bodyOf(result), "$.errors[*].field"))
                .containsExactlyInAnyOrder("broadcastId", "amount", "clientRequestId");
    }

    /** 24자 문자열은 Jackson 기본 변환이면 Base64 UUID로 읽힌다. 표준 36자 표기만 받는다. */
    @ParameterizedTest
    @ValueSource(strings = {"\"\"", "\"abc\"", "\"1-1-1-1-1\"", "\"AAAAAAAAAAAAAAAAAAAAAA==\"", "123", "true",
            "\"0b9f8a1e7c554d0e9a8f1c2d3e4f5a6b\""})
    void clientRequestIdThatIsNotAUuidIsABadRequest(String requestId) throws Exception { // DN-D023 (1)
        assertNotCreated(create(json(broadcast, 5000, null, requestId, donor)), 400, "COMMON_BAD_REQUEST");
    }

    @Test
    void malformedExpectedMemberIdsAreRejected() throws Exception { // G-D026
        String others = "\"broadcastId\":" + broadcast + ",\"amount\":5000,\"clientRequestId\":\"" + UUID.randomUUID()
                + "\"";
        for (Map.Entry<String, String> body : ExpectedMemberBodies.malformed(donor, others).entrySet()) {
            assertNotCreated(create(body.getKey()), 400, body.getValue());
        }
    }

    @Test
    void mismatchedExpectedMemberIsReportedBeforeTheInputRulesAndNotCounted() throws Exception { // DN-T004
        assertNotCreated(create(json(null, 1, "\"\\n\"", null, donor + 1)), 409, "MEMBER_EXPECTED_MEMBER_MISMATCH");
        assertNotCreated(create(json(broadcast, 5000, null, quoted(UUID.randomUUID()), donor + 1)), 409,
                "MEMBER_EXPECTED_MEMBER_MISMATCH");
        assertThat(requestCount()).isNull();
    }

    @Test
    void ownBroadcastIsRejected() throws Exception { // DN-T004
        long mine = fixtures.broadcast(donor, "LIVE");
        assertNotCreated(create(json(mine, 5000, null, quoted(UUID.randomUUID()), donor)), 409,
                "DONATION_SELF_NOT_ALLOWED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"DISABLED", "PENDING", "WITHDRAWN"})
    void inactiveDonorIsDenied(String status) throws Exception { // DN-T004
        jdbc.update("UPDATE members SET account_status = ? WHERE id = ?", status, donor);
        assertNotCreated(create(json(5000, null)), 403, "AUTH_ACCESS_DENIED");
    }

    @Test
    void missingDonorIsUnauthenticated() throws Exception { // DN-D024 (7)
        jdbc.update("DELETE FROM members WHERE id = ?", donor);
        assertNotCreated(create(json(5000, null)), 401, "AUTH_UNAUTHENTICATED");
    }

    /** 비활성 사유가 무엇이든 응답이 완전히 같고, 상태 이름이 들어 있지 않다. */
    @Test
    void inactiveRecipientIsRejectedWithoutRevealingWhy() throws Exception { // DN-T004, DN-D024 (6)
        String first = null;
        for (String status : new String[] {"DISABLED", "PENDING", "WITHDRAWN"}) {
            jdbc.update("UPDATE members SET account_status = ? WHERE id = ?", status, owner);
            ResultActions result = create(json(5000, null));
            assertNotCreated(result, 409, "DONATION_RECIPIENT_UNAVAILABLE");
            String body = bodyOf(result);
            assertThat(body).doesNotContain(status);
            assertThat(JsonPath.<Map<String, Object>>read(body, "$").keySet())
                    .isSubsetOf("type", "title", "status", "detail", "instance", "code");
            assertThat(body).isEqualTo(first == null ? body : first);
            first = body;
        }
    }

    @Test
    void recipientInTheBodyIsIgnored() throws Exception { // DN-T005
        long victim = fixtures.member("ACTIVE");
        String forged = json(5000, null).replaceFirst("\\{", "{\"recipientId\":" + victim + ",\"donorId\":" + victim
                + ",\"status\":\"COMPLETED\",");

        UUID orderId = orderIdOf(create(forged).andExpect(status().isCreated()));

        assertThat(fixtures.row(orderId)).containsEntry("recipient_id", owner).containsEntry("donor_id", donor)
                .containsEntry("status", "PENDING");
    }

    // ---- 멱등성 (DN-T039) ----

    @Test
    void sameRequestReturnsTheSameOrderEvenAfterTheBroadcastEnds() throws Exception {
        UUID requestId = UUID.randomUUID();
        String first = bodyOf(create(json(requestId)).andExpect(status().isCreated()));
        jdbc.update("UPDATE broadcasts SET status = 'ENDED', ended_at = now() WHERE id = ?", broadcast);

        String second = bodyOf(create(json(requestId)).andExpect(status().isOk()));

        assertThat(second).isEqualTo(first);
        assertThat(fixtures.orderCount()).isOne();
    }

    @Test
    void sameRequestDoesNotReplaceAnExpiredOrCanceledOrder() throws Exception {
        UUID requestId = UUID.randomUUID();
        UUID orderId = orderIdOf(create(json(requestId)));
        fixtures.expire(orderId);
        create(json(requestId)).andExpect(status().isOk()).andExpect(jsonPath("$.orderId").value(orderId.toString()))
                .andExpect(jsonPath("$.status").value("EXPIRED"));

        jdbc.update("UPDATE donation_orders SET status = 'CANCELED' WHERE order_id = ?", orderId);
        create(json(requestId)).andExpect(status().isOk()).andExpect(jsonPath("$.orderId").value(orderId.toString()))
                .andExpect(jsonPath("$.status").value("CANCELED"));

        assertThat(fixtures.orderCount()).isOne();
    }

    @Test
    void differentContentWithTheSameRequestIdIsAConflict() throws Exception {
        UUID requestId = UUID.randomUUID();
        create(json(requestId)).andExpect(status().isCreated());
        long otherBroadcast = fixtures.broadcast(fixtures.member("ACTIVE"), "LIVE");

        for (String body : new String[] {json(broadcast, 6000, "\"응원\"", quoted(requestId), donor),
                json(broadcast, 5000, "\"다른 말\"", quoted(requestId), donor),
                json(broadcast, 5000, null, quoted(requestId), donor),
                json(otherBroadcast, 5000, "\"응원\"", quoted(requestId), donor)}) {
            assertProblem(create(body), 409, "DONATION_REQUEST_ID_CONFLICT");
        }
        assertThat(fixtures.orderCount()).isOne();
    }

    @Test
    void anotherDonorMayUseTheSameRequestId() throws Exception {
        UUID requestId = UUID.randomUUID();
        UUID mine = orderIdOf(create(json(requestId)));
        donor = fixtures.member("ACTIVE");

        UUID theirs = orderIdOf(create(json(requestId)).andExpect(status().isCreated()));

        assertThat(theirs).isNotEqualTo(mine);
    }

    // ---- 요청 제한 (DN-T041) ----

    @Test
    void eleventhRequestIsRejectedWhileReadingAndCancellingStillWork() throws Exception {
        UUID requestId = UUID.randomUUID();
        UUID orderId = orderIdOf(create(json(requestId)));
        for (int i = 0; i < 4; i++) {
            create(json(requestId)).andExpect(status().isOk()); // 재요청도 센다
        }
        for (int i = 0; i < 5; i++) { // 자격 거부도 센다
            assertProblem(create(json(Long.MAX_VALUE, 5000, null, quoted(UUID.randomUUID()), donor)), 404,
                    "BROADCAST_NOT_FOUND");
        }

        ResultActions rejected = create(json(requestId));

        assertProblem(rejected, 429, "COMMON_TOO_MANY_REQUESTS");
        long retryAfter = Long.parseLong(rejected.andReturn().getResponse().getHeader(HttpHeaders.RETRY_AFTER));
        assertThat(retryAfter).isBetween(540L, 600L);
        read(orderId, donor).andExpect(status().isOk());
        cancel(orderId, donor).andExpect(status().isOk());
        assertThat(requestCount()).isEqualTo("11");
    }

    // ---- 조회 (DN-T006, DN-T042) ----

    @Test
    void ownerReadsTheSameOrderThatWasCreated() throws Exception {
        String created = bodyOf(create(json(UUID.randomUUID())));

        assertThat(bodyOf(read(JsonPath.read(created, "$.orderId"), donor).andExpect(status().isOk())))
                .isEqualTo(created);
    }

    @Test
    void otherMembersMissingAndMalformedOrdersAreTheSameNotFound() throws Exception {
        UUID orderId = orderIdOf(create(json(UUID.randomUUID())));

        String others = bodyOf(assertProblem(read(orderId, owner), 404, "DONATION_ORDER_NOT_FOUND"));
        String missing = bodyOf(assertProblem(read(UUID.randomUUID(), donor), 404, "DONATION_ORDER_NOT_FOUND"));
        assertThat(JsonPath.<String>read(others, "$.detail")).isEqualTo(JsonPath.read(missing, "$.detail"));
        assertProblem(read("not-a-uuid", donor), 404, "DONATION_ORDER_NOT_FOUND");
        assertProblem(read("1-1-1-1-1", donor), 404, "DONATION_ORDER_NOT_FOUND");
        assertProblem(cancel("not-a-uuid", donor), 404, "DONATION_ORDER_NOT_FOUND");
    }

    @Test
    void anonymousCannotReadOrCancel() throws Exception {
        UUID orderId = orderIdOf(create(json(UUID.randomUUID())));

        assertProblem(mockMvc.perform(get(ORDERS + "/" + orderId)), 401, "AUTH_UNAUTHENTICATED");
        assertProblem(mockMvc.perform(post(ORDERS + "/" + orderId + "/cancel").with(RealCsrf.token(csrf))), 401,
                "AUTH_UNAUTHENTICATED");
        assertProblem(mockMvc.perform(post(ORDERS + "/" + orderId + "/cancel").with(member(donor))), 403,
                "AUTH_CSRF_INVALID");
        assertThat(fixtures.row(orderId)).containsEntry("status", "PENDING");
    }

    @Test
    void expiredPendingOrderIsShownAsExpiredAndCannotBeCanceledWithoutChangingTheRow() throws Exception { // DN-T042
        UUID orderId = orderIdOf(create(json(UUID.randomUUID())));
        fixtures.expire(orderId);
        Map<String, Object> before = fixtures.row(orderId);

        read(orderId, donor).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("EXPIRED"));
        assertProblem(cancel(orderId, donor), 409, "DONATION_ORDER_NOT_CANCELABLE");

        assertThat(fixtures.row(orderId)).isEqualTo(before).containsEntry("status", "PENDING");
    }

    // ---- 결제 포기 (DN-T007) ----

    @Test
    void cancellingIsIdempotentEvenAfterTheExpiry() throws Exception {
        UUID orderId = orderIdOf(create(json(UUID.randomUUID())));

        cancel(orderId, donor).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(7))
                .andExpect(jsonPath("$.orderId").value(orderId.toString()))
                .andExpect(jsonPath("$.status").value("CANCELED"));
        fixtures.expire(orderId);
        cancel(orderId, donor).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELED"));

        assertThat(fixtures.row(orderId)).containsEntry("status", "CANCELED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"APPROVING", "COMPLETED", "FAILED", "EXPIRED", "UNKNOWN", "REFUNDED"})
    void ordersInOtherStatusesAreNotChanged(String status) throws Exception {
        UUID orderId = fixtures.order(donor, owner, broadcast, UUID.randomUUID(), status);

        assertProblem(cancel(orderId, donor), 409, "DONATION_ORDER_NOT_CANCELABLE");

        assertThat(fixtures.row(orderId)).containsEntry("status", status);
    }

    /** 상태와 관계없이 404다. 409나 200이면 다른 회원의 주문이 있다는 사실이 드러난다. */
    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "CANCELED", "COMPLETED"})
    void anotherMembersOrderIsNotFoundAndNotChanged(String status) throws Exception {
        UUID orderId = fixtures.order(donor, owner, broadcast, UUID.randomUUID(), status);

        assertProblem(cancel(orderId, owner), 404, "DONATION_ORDER_NOT_FOUND");
        assertProblem(cancel(UUID.randomUUID(), owner), 404, "DONATION_ORDER_NOT_FOUND");

        assertThat(fixtures.row(orderId)).containsEntry("status", status);
    }
}
