package com.yhs.livestreaming.donation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static testsupport.TestAuthentications.member;

import com.jayway.jsonpath.JsonPath;
import com.yhs.livestreaming.donation.app.DonationReconciliationService;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import testsupport.AppIntegrationTest;
import testsupport.RealCsrf;

/**
 * DN-T071·T015·T034: 주문 생성 → 승인 → 대사를 실제 {@code TossPaymentsClient}와 HTTP 대역으로 잇는다. 오류 코드별 분류와 타임아웃은 donation
 * 모듈의 {@code TossPaymentsClientTest}가 본다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@AppIntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class DonationHttpPaymentIntegrationTest {

    private static final TossHttpStub TOSS = new TossHttpStub();
    private static final String ORDERS = "/api/v1/donations/orders";
    private static final int AMOUNT = 7_000;

    @DynamicPropertySource
    static void toss(DynamicPropertyRegistry registry) {
        registry.add("toss.payments.base-url", TOSS::url);
    }

    @AfterAll
    static void stopToss() {
        TOSS.close();
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private DonationReconciliationService reconciliation;

    @Autowired
    private JdbcTemplate jdbc;

    private final String key = "tgen_" + UUID.randomUUID();
    private DonationFixtures fixtures;
    private String csrf;
    private long donor;
    private UUID orderId;

    @BeforeEach
    void setUp() throws Exception {
        fixtures = new DonationFixtures(jdbc);
        csrf = RealCsrf.issue(mockMvc);
        donor = fixtures.member("ACTIVE");
        long broadcast = fixtures.broadcast(fixtures.member("ACTIVE"), "LIVE");
        MockHttpServletResponse created = send(ORDERS, "{\"broadcastId\":" + broadcast + ",\"amount\":" + AMOUNT
                + ",\"message\":\"응원\",\"clientRequestId\":\"" + UUID.randomUUID() + "\",\"expectedMemberId\":" + donor
                + "}");
        assertThat(created.getStatus()).isEqualTo(201);
        orderId = UUID.fromString(JsonPath.read(created.getContentAsString(), "$.orderId"));
    }

    @AfterEach
    void cleanUp() {
        fixtures.cleanUp();
    }

    private MockHttpServletResponse send(String path, String body) throws Exception {
        return mockMvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(body).with(member(donor))
                .with(RealCsrf.token(csrf))).andReturn().getResponse();
    }

    private MockHttpServletResponse confirm() throws Exception {
        return send(ORDERS + "/" + orderId + "/confirm", "{\"paymentKey\":\"" + key + "\",\"amount\":" + AMOUNT + "}");
    }

    private void approvalReturns(TossHttpStub.Reply reply) {
        TOSS.approvals.put(key, reply);
    }

    private TossHttpStub.Reply paid() {
        return TossHttpStub.payment(key, orderId, "DONE", AMOUNT, AMOUNT);
    }

    private void assertResponse(MockHttpServletResponse response, int status, String field, String value) throws Exception {
        String body = response.getContentAsString(StandardCharsets.UTF_8);
        assertThat(response.getStatus()).as(body).isEqualTo(status);
        assertThat(JsonPath.<String>read(body, "$." + field)).isEqualTo(value);
        assertThat(body).doesNotContain(key, TossHttpStub.CARD_NUMBER, TossHttpStub.PHONE, "REJECT_CARD_COMPANY");
    }

    private void assertStored(String status, int rows) {
        assertThat(fixtures.row(orderId)).containsEntry("status", status);
        assertThat(fixtures.count("donations")).isEqualTo(rows);
        assertThat(fixtures.count("donation_outbox")).isEqualTo(rows);
    }

    private void assertConfirmedOnce() {
        assertStored("COMPLETED", 1);
        assertThat(jdbc.queryForMap("SELECT d.amount, d.donor_id, d.message, x.status, x.payload ->> 'orderId' AS order_id, "
                + "x.payload ->> 'amount' AS event_amount FROM donations d JOIN donation_outbox x ON x.donation_id = d.id"))
                .containsEntry("amount", (long) AMOUNT).containsEntry("donor_id", donor).containsEntry("message", "응원")
                .containsEntry("status", "PENDING").containsEntry("order_id", orderId.toString())
                .containsEntry("event_amount", Integer.toString(AMOUNT));
        assertThat(TOSS.approved.stream().filter(key::equals)).as("승인은 한 번만 요청한다").hasSize(1);
        assertNothingSensitiveIsStored();
    }

    /** PG가 돌려준 카드번호·전화번호가 거래 테이블 어디에도 없다(DN-T034). */
    private void assertNothingSensitiveIsStored() {
        for (String table : List.of("donation_orders", "donations", "donation_outbox")) {
            assertThat(jdbc.queryForList("SELECT to_jsonb(t)::text FROM " + table + " t", String.class))
                    .isNotEmpty().noneMatch(row -> row.contains(TossHttpStub.CARD_NUMBER) || row.contains(TossHttpStub.PHONE));
        }
    }

    @Test
    void anApprovedPaymentEndsAsOneDonation(CapturedOutput output) throws Exception {
        approvalReturns(paid());

        assertResponse(confirm(), 200, "status", "COMPLETED");

        assertConfirmedOnce();
        assertThat(output).doesNotContain(key, TossHttpStub.CARD_NUMBER, TossHttpStub.PHONE);
    }

    @Test
    void aRejectedPaymentLeavesTheOrderWithoutADonation() throws Exception {
        approvalReturns(new TossHttpStub.Reply(403, "{\"code\":\"REJECT_CARD_COMPANY\",\"message\":\"카드사 거절\"}"));

        assertResponse(confirm(), 409, "code", "DONATION_PAYMENT_REJECTED");

        assertStored("FAILED", 0);
    }

    /** Toss는 승인했지만 응답이 오지 않았다. */
    @Test
    void aLostApprovalResponseIsRecoveredByLookup() throws Exception {
        approvalReturns(TossHttpStub.NO_RESPONSE);
        assertResponse(confirm(), 202, "status", "UNKNOWN");
        assertStored("UNKNOWN", 0);
        TOSS.lookups.put(key, paid());

        reconciliation.reconcile();

        assertConfirmedOnce();
        assertResponse(mockMvc.perform(get(ORDERS + "/" + orderId).with(member(donor))).andReturn().getResponse(), 200,
                "status", "COMPLETED");
    }

    /** 승인 결과를 저장하는 트랜잭션이 실패해 APPROVING으로 남은 주문. 고착 시간 2분은 선점 시각을 옮겨 대신한다. */
    @Test
    void anApprovalThatCouldNotBeStoredIsRecoveredByLookup() throws Exception { // DN-T015
        approvalReturns(paid());
        TOSS.lookups.put(key, paid());
        jdbc.execute("ALTER TABLE donation_outbox ADD CONSTRAINT test_reject CHECK (false) NOT VALID");
        try {
            assertResponse(confirm(), 202, "status", "APPROVING");
        } finally {
            jdbc.execute("ALTER TABLE donation_outbox DROP CONSTRAINT test_reject");
        }
        assertStored("APPROVING", 0);
        reconciliation.reconcile();
        assertStored("APPROVING", 0); // 처리 중일 수 있는 동안은 건드리지 않는다
        jdbc.update("UPDATE donation_orders SET updated_at = updated_at - interval '3 minutes'");

        reconciliation.reconcile();

        assertConfirmedOnce();
    }
}
