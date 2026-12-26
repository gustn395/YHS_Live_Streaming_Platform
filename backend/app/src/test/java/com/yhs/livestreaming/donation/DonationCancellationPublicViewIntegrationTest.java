package com.yhs.livestreaming.donation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static testsupport.TestAuthentications.member;

import com.jayway.jsonpath.JsonPath;
import com.yhs.livestreaming.donation.app.DonationReconciliationService;
import com.yhs.livestreaming.donation.app.GatewayPayment;
import com.yhs.livestreaming.donation.app.GatewayPaymentStatus;
import com.yhs.livestreaming.donation.app.PaymentLookupResult;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import testsupport.AppIntegrationTest;
import testsupport.RealCsrf;

/**
 * DN-T072·T018·T019·T023·T024·T034·T053: 승인으로 확정한 후원의 외부 취소를 대사가 반영하면 공개 목록·합계에서 그 후원만 빠진다. 공개 조건 자체와 없는
 * 방송의 응답은 {@link PublicDonationApiIntegrationTest}가 본다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@AppIntegrationTest
@Import(DonationConfirmIntegrationTest.StubGatewayConfiguration.class)
class DonationCancellationPublicViewIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private StubPaymentGateway gateway;

    @Autowired
    private DonationReconciliationService reconciliation;

    @Autowired
    private JdbcTemplate jdbc;

    /** 결제마다 조회하면 나오는 상태와 잔액. */
    private final Map<String, GatewayPayment> payments = new HashMap<>();
    private DonationFixtures fixtures;
    private String csrf;
    private long donor;
    private long owner;
    private long broadcast;

    @BeforeEach
    void setUp() throws Exception {
        gateway.reset();
        gateway.lookup = key -> new PaymentLookupResult.Found(payments.get(key));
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

    private record Paid(UUID orderId, String key, long amount) {
    }

    /** 승인 API로 확정한 후원. 금액을 모두 다르게 두면 합계만으로 어느 후원이 들어 있는지 알 수 있다. */
    private Paid donate(long amount) throws Exception {
        Paid paid = new Paid(fixtures.order(donor, owner, broadcast, UUID.randomUUID(), "PENDING"),
                "tgen_" + UUID.randomUUID(), amount);
        jdbc.update("UPDATE donation_orders SET amount = ?, message = ? WHERE order_id = ?", amount, "응원 " + amount,
                paid.orderId());
        mockMvc.perform(post("/api/v1/donations/orders/" + paid.orderId() + "/confirm")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"paymentKey\":\"" + paid.key() + "\",\"amount\":" + amount + "}")
                .with(member(donor)).with(RealCsrf.token(csrf))).andExpect(status().isOk());
        pgHas(paid, GatewayPaymentStatus.DONE, amount);
        return paid;
    }

    private void pgHas(Paid paid, GatewayPaymentStatus status, long balance) {
        payments.put(paid.key(), new GatewayPayment(paid.key(), paid.orderId().toString(), status, paid.amount(), "KRW",
                balance, Instant.now(), true));
    }

    /** 완료 거래의 다음 정기 조회는 하루 뒤라 일정만 앞당긴다. */
    private void reconcileAll() {
        gateway.lookups.clear();
        jdbc.update("UPDATE donation_orders SET next_lookup_at = now() WHERE status = 'COMPLETED'");
        reconciliation.reconcile();
    }

    private String read(String suffix) throws Exception {
        return mockMvc.perform(get("/api/v1/broadcasts/" + broadcast + "/donations" + suffix))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private List<Map<String, Object>> items() throws Exception {
        return JsonPath.read(read(""), "$.items");
    }

    private void assertSummary(int totalAmount, int count) throws Exception {
        assertThat(JsonPath.<Map<String, Object>>read(read("/summary"), "$"))
                .containsExactlyInAnyOrderEntriesOf(Map.of("totalAmount", totalAmount, "donationCount", count));
    }

    private void assertOrder(Paid paid, String status, boolean partial, boolean canceled) {
        assertThat(jdbc.queryForMap("SELECT o.status, o.partial_canceled_at IS NOT NULL AS partial, "
                + "d.canceled_at IS NOT NULL AS canceled FROM donation_orders o JOIN donations d ON d.order_id = o.id "
                + "WHERE o.order_id = ?", paid.orderId()))
                .containsEntry("status", status).containsEntry("partial", partial).containsEntry("canceled", canceled);
    }

    private void assertAllRowsRemain() {
        assertThat(fixtures.count("donation_orders")).isEqualTo(5);
        assertThat(fixtures.count("donations")).isEqualTo(5);
        assertThat(fixtures.count("donation_outbox")).isEqualTo(5);
    }

    @Test
    void onlyCanceledDonationsLeaveThePublicView() throws Exception {
        Paid first = donate(1_000);
        Paid full = donate(2_000);
        Paid partial = donate(4_000);
        Paid inParts = donate(8_000);
        Paid last = donate(16_000);
        List<Map<String, Object>> before = items();
        assertThat(before).extracting(item -> item.get("amount")).containsExactly(16_000, 8_000, 4_000, 2_000, 1_000);
        assertSummary(31_000, 5);
        List<Map<String, Object>> untouched = List.of(before.get(0), before.get(4));

        pgHas(full, GatewayPaymentStatus.CANCELED, 0);
        pgHas(partial, GatewayPaymentStatus.PARTIAL_CANCELED, 3_000);
        pgHas(inParts, GatewayPaymentStatus.PARTIAL_CANCELED, 5_000);
        reconcileAll();

        assertThat(gateway.lookups).as("정상 후원도 조회했다").hasSize(5);
        assertOrder(full, "REFUNDED", false, true);
        assertOrder(partial, "COMPLETED", true, false);
        assertOrder(inParts, "COMPLETED", true, false);
        assertThat(items()).isEqualTo(untouched);
        assertSummary(17_000, 2);

        pgHas(inParts, GatewayPaymentStatus.PARTIAL_CANCELED, 0); // 남은 금액까지 취소했다
        reconcileAll();

        assertOrder(inParts, "REFUNDED", true, true);
        assertOrder(partial, "COMPLETED", true, false);
        assertOrder(first, "COMPLETED", false, false);
        assertOrder(last, "COMPLETED", false, false);
        assertThat(items()).isEqualTo(untouched);
        assertSummary(17_000, 2);
        assertAllRowsRemain();

        deleteBroadcast();

        for (String suffix : List.of("", "/summary")) {
            mockMvc.perform(get("/api/v1/broadcasts/" + broadcast + "/donations" + suffix)).andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("BROADCAST_NOT_FOUND"));
        }
        assertAllRowsRemain();
    }

    /** 방송이 끝난 뒤 방송자가 실제 삭제 API로 지운다. */
    private void deleteBroadcast() throws Exception {
        jdbc.update("UPDATE broadcasts SET status = 'ENDED', ended_at = now() WHERE id = ?", broadcast);
        mockMvc.perform(delete("/api/v1/broadcasts/" + broadcast).with(member(owner)).with(RealCsrf.token(csrf)))
                .andExpect(status().isNoContent());
    }
}
