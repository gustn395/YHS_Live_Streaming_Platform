package com.yhs.livestreaming.donation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static testsupport.TestAuthentications.member;

import com.jayway.jsonpath.JsonPath;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import testsupport.AppIntegrationTest;
import testsupport.RealCsrf;

/**
 * DN-T031·T002·T010: 등록된 Donation API마다 인증·CSRF·소유자 검사가 정한 대로인지 한 표로 확인한다. 표에 없는 API가 생기면 실패한다. Webhook 체인이
 * 다른 경로와 메서드를 열지 않는지는 {@link DonationWebhookIntegrationTest}가 본다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@AppIntegrationTest
@Import(DonationConfirmIntegrationTest.StubGatewayConfiguration.class)
class DonationSecurityIntegrationTest {

    private enum Access {
        /** 로그인과 CSRF 토큰이 필요하다. */
        MEMBER_WRITE,
        /** {@link #MEMBER_WRITE}이면서 자기 주문만 된다. */
        OWNER_WRITE,
        /** 로그인이 필요하고 자기 주문만 된다. */
        OWNER_READ,
        PUBLIC_READ,
        /** 로그인도 CSRF 토큰도 보지 않는다. */
        WEBHOOK
    }

    private static final Map<String, Access> EXPECTED = Map.of(
            "POST /api/v1/donations/orders", Access.MEMBER_WRITE,
            "GET /api/v1/donations/orders/{orderId}", Access.OWNER_READ,
            "POST /api/v1/donations/orders/{orderId}/cancel", Access.OWNER_WRITE,
            "POST /api/v1/donations/orders/{orderId}/confirm", Access.OWNER_WRITE,
            "GET /api/v1/broadcasts/{broadcastId:\\d+}/donations", Access.PUBLIC_READ,
            "GET /api/v1/broadcasts/{broadcastId:\\d+}/donations/summary", Access.PUBLIC_READ,
            "POST /api/v1/donations/webhooks/toss", Access.WEBHOOK);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping mappings;

    @Autowired
    private StubPaymentGateway gateway;

    @Autowired
    private JdbcTemplate jdbc;

    private DonationFixtures fixtures;
    private String csrf;
    private long donor;
    private long owner;
    private long broadcast;
    private UUID orderId;

    @BeforeEach
    void setUp() throws Exception {
        gateway.reset();
        fixtures = new DonationFixtures(jdbc);
        csrf = RealCsrf.issue(mockMvc);
        donor = fixtures.member("ACTIVE");
        owner = fixtures.member("ACTIVE");
        broadcast = fixtures.broadcast(owner, "LIVE");
        orderId = fixtures.order(donor, owner, broadcast, UUID.randomUUID(), "PENDING");
    }

    @AfterEach
    void cleanUp() {
        fixtures.cleanUp();
    }

    /** 검사를 모두 통과하면 성공하는 본문. 거부가 본문 오류 때문이 아님을 보장한다. */
    private String bodyOf(String endpoint) {
        if (endpoint.endsWith("/confirm")) {
            return "{\"paymentKey\":\"tgen_security\",\"amount\":5000}";
        }
        if (endpoint.endsWith("/toss")) {
            return "{\"eventType\":\"PAYMENT_STATUS_CHANGED\",\"data\":{\"orderId\":\"" + orderId
                    + "\",\"paymentKey\":\"tgen_security\",\"status\":\"DONE\"}}";
        }
        return "{\"broadcastId\":" + broadcast + ",\"amount\":5000,\"clientRequestId\":\"" + UUID.randomUUID()
                + "\",\"expectedMemberId\":" + donor + "}";
    }

    private MockHttpServletRequestBuilder call(String endpoint) {
        String[] parts = endpoint.split(" ");
        String path = parts[1].replace("{orderId}", orderId.toString())
                .replace("{broadcastId:\\d+}", Long.toString(broadcast));
        MockHttpServletRequestBuilder call = request(HttpMethod.valueOf(parts[0]), path);
        return parts[0].equals("POST") ? call.contentType(MediaType.APPLICATION_JSON).content(bodyOf(endpoint)) : call;
    }

    private void assertRejected(String endpoint, MockHttpServletRequestBuilder call, int status, String code) throws Exception {
        MockHttpServletResponse response = mockMvc.perform(call).andReturn().getResponse();
        assertThat(response.getStatus()).as(endpoint).isEqualTo(status);
        assertThat(JsonPath.<String>read(response.getContentAsString(), "$.code")).as(endpoint).isEqualTo(code);
        assertThat(fixtures.row(orderId)).as(endpoint).containsEntry("status", "PENDING").containsEntry("payment_key", null);
        assertThat(fixtures.orderCount()).as(endpoint).isEqualTo(1);
        assertThat(gateway.calls).as(endpoint).isEmpty();
    }

    private void assertAccepted(String endpoint, MockHttpServletRequestBuilder call) throws Exception {
        assertThat(mockMvc.perform(call).andReturn().getResponse().getStatus()).as(endpoint).isBetween(200, 201);
    }

    @Test
    void everyEndpointIsInTheTable() {
        Map<String, Object> registered = new TreeMap<>();
        mappings.getHandlerMethods().forEach((mapping, handler) -> {
            if (handler.getBeanType().getPackageName().startsWith("com.yhs.livestreaming.donation")) {
                assertThat(mapping.getMethodsCondition().getMethods())
                        .as("HTTP 메서드를 정하지 않아 표와 비교할 수 없는 API: %s %s", mapping.getPatternValues(), handler).isNotEmpty();
                mapping.getMethodsCondition().getMethods().forEach(method -> mapping.getPatternValues()
                        .forEach(path -> registered.put(method + " " + path, handler)));
            }
        });
        assertThat(registered.keySet()).containsExactlyInAnyOrderElementsOf(EXPECTED.keySet());
    }

    @Test
    void everyEndpointEnforcesItsRule() throws Exception {
        for (Map.Entry<String, Access> entry : EXPECTED.entrySet()) {
            String endpoint = entry.getKey();
            Access access = entry.getValue();
            boolean write = access == Access.MEMBER_WRITE || access == Access.OWNER_WRITE;
            if (write) {
                assertRejected(endpoint, call(endpoint).with(RealCsrf.token(csrf)), 401, "AUTH_UNAUTHENTICATED");
                assertRejected(endpoint, call(endpoint).with(member(donor)), 403, "AUTH_CSRF_INVALID");
            }
            if (access == Access.OWNER_WRITE) {
                assertRejected(endpoint, call(endpoint).with(member(owner)).with(RealCsrf.token(csrf)), 404,
                        "DONATION_ORDER_NOT_FOUND");
            }
            if (access == Access.OWNER_READ) {
                assertRejected(endpoint, call(endpoint), 401, "AUTH_UNAUTHENTICATED");
                assertRejected(endpoint, call(endpoint).with(member(owner)), 404, "DONATION_ORDER_NOT_FOUND");
            }
            if (access == Access.PUBLIC_READ || access == Access.WEBHOOK) {
                assertAccepted(endpoint, call(endpoint));
            }
        }
    }

    /** 위의 거부가 요청 자체의 잘못 때문이 아니라는 대조군. */
    @Test
    void theSameRequestsSucceedForTheOwner() throws Exception {
        for (String endpoint : EXPECTED.keySet()) {
            fixtures.cleanUp();
            setUp();
            assertAccepted(endpoint, call(endpoint).with(member(donor)).with(RealCsrf.token(csrf)));
        }
    }
}
