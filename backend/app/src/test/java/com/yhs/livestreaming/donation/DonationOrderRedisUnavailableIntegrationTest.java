package com.yhs.livestreaming.donation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static testsupport.TestAuthentications.member;

import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import testsupport.CapturingOtpMailSenderConfiguration;
import testsupport.PostgresTestcontainersConfiguration;
import testsupport.RealCsrf;
import testsupport.SecurityTestEndpoints;
import testsupport.StubBreachedPasswordCheckerConfiguration;

/**
 * DN-T041(DN-D022 (3)·(4)): Redis를 쓸 수 없으면 새 주문은 503이고 저장되지 않지만, 요청 제한이 없는 조회·결제 포기는 계속 동작한다. 인증은 대역이라
 * 세션 저장소를 거치지 않는다. 설정은 {@code RedisUnavailableIntegrationTest}와 같아 컨텍스트를 함께 쓴다.
 */
@SpringBootTest(properties = {
        "spring.data.redis.host=127.0.0.1",
        "spring.data.redis.port=1",
        "spring.data.redis.timeout=500ms",
        "spring.data.redis.connect-timeout=300ms"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import({PostgresTestcontainersConfiguration.class, StubBreachedPasswordCheckerConfiguration.class,
        CapturingOtpMailSenderConfiguration.class, SecurityTestEndpoints.class})
class DonationOrderRedisUnavailableIntegrationTest {

    private static final String ORDERS = "/api/v1/donations/orders";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @AfterEach
    void cleanUp() {
        new DonationFixtures(jdbc).cleanUp();
    }

    @Test
    void newOrdersAreRejectedButExistingOrdersStillWork() throws Exception {
        DonationFixtures fixtures = new DonationFixtures(jdbc);
        long donor = fixtures.member("ACTIVE");
        long owner = fixtures.member("ACTIVE");
        long broadcast = fixtures.broadcast(owner, "LIVE");
        UUID existing = fixtures.order(donor, owner, broadcast, UUID.randomUUID(), "PENDING");
        String csrf = RealCsrf.issue(mockMvc);

        mockMvc.perform(post(ORDERS).with(member(donor)).with(RealCsrf.token(csrf))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"broadcastId\":" + broadcast + ",\"amount\":5000,\"clientRequestId\":\""
                                + UUID.randomUUID() + "\",\"expectedMemberId\":" + donor + "}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("COMMON_RATE_LIMIT_UNAVAILABLE"));
        assertThat(fixtures.orderCount()).isOne();

        mockMvc.perform(get(ORDERS + "/" + existing).with(member(donor))).andExpect(status().isOk());
        mockMvc.perform(post(ORDERS + "/" + existing + "/cancel").with(member(donor)).with(RealCsrf.token(csrf)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELED"));
    }
}
