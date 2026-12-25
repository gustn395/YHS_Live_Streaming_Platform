package com.yhs.livestreaming.donation;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.yhs.livestreaming.global.openapi.OpenApiConfig;
import java.util.List;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import testsupport.AppIntegrationTest;

/** DN-T032(DN-W03·DN-W04·DN-W07 몫): 후원 API의 Spec이 실제 응답({@link DonationOrderApiIntegrationTest}, {@link DonationConfirmIntegrationTest},
 * {@link PublicDonationApiIntegrationTest})과 같은 상태·코드·보안 요구사항을 문서화한다(G-D008). */
@SpringBootTest(properties = {"springdoc.api-docs.enabled=true", "springdoc.swagger-ui.enabled=true"})
@AutoConfigureMockMvc
@AppIntegrationTest
class DonationOpenApiIntegrationTest {

    private static final String CREATE = "$.paths['/api/v1/donations/orders'].post";
    private static final String READ = "$.paths['/api/v1/donations/orders/{orderId}'].get";
    private static final String CANCEL = "$.paths['/api/v1/donations/orders/{orderId}/cancel'].post";
    private static final String CONFIRM = "$.paths['/api/v1/donations/orders/{orderId}/confirm'].post";
    private static final String LIST = "$.paths['/api/v1/broadcasts/{broadcastId}/donations'].get";
    private static final String SUMMARY = "$.paths['/api/v1/broadcasts/{broadcastId}/donations/summary'].get";
    private static final String SCHEMAS = "$.components.schemas.";
    private static final String ORDER_REF = "#/components/schemas/DonationOrderResponse";

    @Autowired
    private MockMvc mockMvc;

    private ResultActions docs;

    @BeforeEach
    void readDocs() throws Exception {
        docs = mockMvc.perform(get("/v3/api-docs")).andExpect(status().isOk());
    }

    private void expectProblem(String operation, String status, String... codes) throws Exception {
        String response = operation + ".responses['" + status + "']";
        docs.andExpect(jsonPath(response + ".content['application/problem+json'].schema['$ref']")
                .value("#/components/schemas/ProblemDetail"));
        for (String code : codes) {
            docs.andExpect(jsonPath(response + ".description", Matchers.containsString(code)));
        }
    }

    private void expectOrder(String operation, String status) throws Exception {
        docs.andExpect(jsonPath(operation + ".responses['" + status + "'].content['application/json'].schema['$ref']")
                .value(ORDER_REF));
    }

    private void expectCookieAndCsrf(String operation) throws Exception {
        docs.andExpect(jsonPath(operation + ".tags[0]").value("Donation"))
                .andExpect(jsonPath(operation + ".security", Matchers.hasSize(1))) // 원소 하나 = "쿠키 그리고 CSRF"
                .andExpect(jsonPath(operation + ".security[0].keys()", Matchers.containsInAnyOrder(
                        OpenApiConfig.ACCESS_TOKEN_COOKIE_SCHEME, OpenApiConfig.CSRF_HEADER_SCHEME)));
    }

    @Test
    void theWebhookIsNotDocumented() throws Exception { // DN-D054 (1)
        docs.andExpect(jsonPath("$.paths.keys()", Matchers.hasItem("/api/v1/donations/orders")))
                .andExpect(jsonPath("$.paths.keys()", Matchers.not(Matchers.hasItem(Matchers.containsString("webhook")))));
    }

    @Test
    void createSpecDocumentsEveryResponse() throws Exception {
        expectCookieAndCsrf(CREATE);
        docs.andExpect(jsonPath(CREATE + ".responses.keys()", Matchers.containsInAnyOrder("200", "201", "400", "401",
                "403", "404", "409", "429", "500", "503")))
                .andExpect(jsonPath(CREATE + ".responses['429'].headers.keys()", Matchers.contains("Retry-After")));
        expectOrder(CREATE, "200");
        expectOrder(CREATE, "201");
        expectProblem(CREATE, "400", "COMMON_INVALID_INPUT", "COMMON_BAD_REQUEST");
        expectProblem(CREATE, "401", "AUTH_UNAUTHENTICATED");
        expectProblem(CREATE, "403", "AUTH_ACCESS_DENIED", "AUTH_CSRF_INVALID");
        expectProblem(CREATE, "404", "BROADCAST_NOT_FOUND");
        expectProblem(CREATE, "409", "MEMBER_EXPECTED_MEMBER_MISMATCH", "DONATION_REQUEST_ID_CONFLICT",
                "DONATION_BROADCAST_NOT_LIVE", "DONATION_SELF_NOT_ALLOWED", "DONATION_RECIPIENT_UNAVAILABLE");
        expectProblem(CREATE, "429", "COMMON_TOO_MANY_REQUESTS");
        expectProblem(CREATE, "500", "COMMON_INTERNAL_ERROR");
        expectProblem(CREATE, "503", "COMMON_RATE_LIMIT_UNAVAILABLE", "AUTH_SESSION_STORE_UNAVAILABLE");
    }

    @Test
    void readSpecNeedsOnlyTheCookie() throws Exception {
        docs.andExpect(jsonPath(READ + ".security", Matchers.hasSize(1)))
                .andExpect(jsonPath(READ + ".security[0].keys()",
                        Matchers.contains(OpenApiConfig.ACCESS_TOKEN_COOKIE_SCHEME)))
                .andExpect(jsonPath(READ + ".parameters[*].name", Matchers.contains("orderId")))
                .andExpect(jsonPath(READ + ".parameters[0].schema.format").value("uuid"))
                .andExpect(jsonPath(READ + ".responses.keys()",
                        Matchers.containsInAnyOrder("200", "401", "404", "500", "503")));
        expectOrder(READ, "200");
        expectProblem(READ, "404", "DONATION_ORDER_NOT_FOUND");
    }

    @Test
    void cancelSpecDocumentsEveryResponse() throws Exception {
        expectCookieAndCsrf(CANCEL);
        docs.andExpect(jsonPath(CANCEL + ".requestBody").doesNotExist())
                .andExpect(jsonPath(CANCEL + ".responses.keys()",
                        Matchers.containsInAnyOrder("200", "401", "403", "404", "409", "500", "503")));
        expectOrder(CANCEL, "200");
        expectProblem(CANCEL, "403", "AUTH_CSRF_INVALID");
        expectProblem(CANCEL, "404", "DONATION_ORDER_NOT_FOUND");
        expectProblem(CANCEL, "409", "DONATION_ORDER_NOT_CANCELABLE");
    }

    @Test
    void confirmSpecDocumentsEveryResponse() throws Exception {
        expectCookieAndCsrf(CONFIRM);
        docs.andExpect(jsonPath(CONFIRM + ".responses.keys()",
                Matchers.containsInAnyOrder("200", "202", "400", "401", "403", "404", "409", "500", "503")));
        expectOrder(CONFIRM, "200");
        expectOrder(CONFIRM, "202");
        docs.andExpect(jsonPath(CONFIRM + ".responses['202'].description", // DN-D028 (2), DN-D026 (6)
                Matchers.allOf(Matchers.containsString("마지막으로 확인된 상태"), Matchers.containsString("실제 상태와 다를 수"),
                        Matchers.containsString("기존 주문 조회"))));
        expectProblem(CONFIRM, "400", "COMMON_INVALID_INPUT", "COMMON_BAD_REQUEST");
        expectProblem(CONFIRM, "401", "AUTH_UNAUTHENTICATED");
        expectProblem(CONFIRM, "403", "AUTH_CSRF_INVALID");
        expectProblem(CONFIRM, "404", "DONATION_ORDER_NOT_FOUND");
        expectProblem(CONFIRM, "409", "DONATION_AMOUNT_MISMATCH", "DONATION_PAYMENT_KEY_MISMATCH",
                "DONATION_PAYMENT_REJECTED", "DONATION_ORDER_NOT_CONFIRMABLE");
        expectProblem(CONFIRM, "500", "COMMON_INTERNAL_ERROR");
        expectProblem(CONFIRM, "503", "AUTH_SESSION_STORE_UNAVAILABLE");
        String request = SCHEMAS + "DonationConfirmRequest";
        docs.andExpect(jsonPath(request + ".properties.keys()", Matchers.containsInAnyOrder("paymentKey", "amount")))
                .andExpect(jsonPath(request + ".required", Matchers.containsInAnyOrder("paymentKey", "amount")))
                .andExpect(jsonPath(request + ".properties.amount.type").value("integer"));
    }

    @Test
    void schemasMatchTheActualFields() throws Exception {
        String request = SCHEMAS + "DonationOrderCreateRequest";
        String response = SCHEMAS + "DonationOrderResponse";
        docs.andExpect(jsonPath(request + ".properties.keys()", Matchers.containsInAnyOrder("broadcastId", "amount",
                        "message", "clientRequestId", "expectedMemberId")))
                .andExpect(jsonPath(request + ".required", Matchers.containsInAnyOrder("broadcastId", "amount",
                        "clientRequestId", "expectedMemberId")))
                .andExpect(jsonPath(request + ".properties.amount.type").value("integer"))
                .andExpect(jsonPath(request + ".properties.clientRequestId.format").value("uuid"))
                .andExpect(jsonPath(response + ".properties.keys()", Matchers.containsInAnyOrder("orderId",
                        "broadcastId", "amount", "message", "status", "expiresAt", "createdAt")))
                .andExpect(jsonPath(response + ".required", Matchers.hasSize(7)))
                .andExpect(jsonPath(response + ".properties.status.enum", Matchers.hasSize(8)));
    }

    @Test
    void publicReadsNeedNoCredentialsAndDocumentEveryResponse() throws Exception { // DN-W07
        for (String operation : List.of(LIST, SUMMARY)) {
            expectProblem(operation, "400", "COMMON_INVALID_INPUT");
            docs.andExpect(jsonPath(operation + ".tags[0]").value("Donation"))
                    .andExpect(jsonPath(operation + ".security").doesNotExist())
                    .andExpect(jsonPath(operation + ".responses.keys()", operation.equals(SUMMARY)
                            ? Matchers.containsInAnyOrder("200", "400", "404", "500", "503")
                            : Matchers.containsInAnyOrder("200", "400", "404", "500")));
            expectProblem(operation, "404", "BROADCAST_NOT_FOUND");
            expectProblem(operation, "500", "COMMON_INTERNAL_ERROR");
        }
        expectProblem(SUMMARY, "503", "DONATION_SUMMARY_BUSY"); // DN-D059
        docs.andExpect(jsonPath(LIST + ".parameters[*].name", Matchers.contains("broadcastId", "cursor", "size")))
                .andExpect(jsonPath(LIST + ".parameters[?(@.in == 'query')].required",
                        Matchers.everyItem(Matchers.is(false))));
    }

    @Test
    void publicSchemasExposeOnlyTheDecidedFields() throws Exception { // DN-D048, DN-D050, DN-D053
        docs.andExpect(jsonPath(SCHEMAS + "PublicDonationPageResponse.properties.keys()",
                        Matchers.containsInAnyOrder("items", "nextCursor", "hasNext")))
                .andExpect(jsonPath(SCHEMAS + "PublicDonationPageResponse.properties.nextCursor.type",
                        Matchers.containsInAnyOrder("string", "null")))
                .andExpect(jsonPath(SCHEMAS + "PublicDonationResponse.properties.keys()", Matchers.containsInAnyOrder(
                        "donationId", "donorNickname", "amount", "message", "completedAt")))
                .andExpect(jsonPath(SCHEMAS + "PublicDonationResponse.properties.message.type",
                        Matchers.containsInAnyOrder("string", "null")))
                .andExpect(jsonPath(SCHEMAS + "DonationSummaryResponse.properties.keys()",
                        Matchers.containsInAnyOrder("totalAmount", "donationCount")))
                .andExpect(jsonPath(SCHEMAS + "DonationSummaryResponse.properties.totalAmount.format").value("int64"));
    }
}
