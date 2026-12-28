package com.yhs.livestreaming.chat;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.yhs.livestreaming.global.openapi.OpenApiConfig;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import testsupport.AppIntegrationTest;

/**
 * CH-T035(CH-W03 몫): 기록 조회 Spec이 공개이고 실제 응답(200·400·404·500, ChatHistoryApiIntegrationTest)과 같은 형식·코드를
 * 문서화한다(G-D008). CH-W08 몫: 메시지 삭제 Spec은 쿠키와 CSRF가 모두 필요하고 실제 응답(204·400·401·403·404,
 * ChatMessageDeleteIntegrationTest)과 인증 저장소 장애 503(G-D018)을 문서화한다.
 */
@SpringBootTest(properties = {"springdoc.api-docs.enabled=true", "springdoc.swagger-ui.enabled=true"})
@AutoConfigureMockMvc
@AppIntegrationTest
class ChatOpenApiIntegrationTest {

    private static final String HISTORY = "$.paths['/api/v1/broadcasts/{broadcastId}/chats'].get";
    private static final String DELETE = "$.paths['/api/v1/broadcasts/{broadcastId}/chats/{messageId}'].delete";
    private static final String CONNECTIONS = "$.paths['/api/v1/broadcasts/{broadcastId}/chats/connections'].get";
    private static final String PROBLEM = ".content['application/problem+json'].schema['$ref']";
    private static final String PROBLEM_REF = "#/components/schemas/ProblemDetail";
    private static final String RESPONSE = "$.components.schemas.ChatHistoryResponse.properties";
    private static final String ITEM = "$.components.schemas.ChatMessageResponse.properties";

    @Autowired
    private MockMvc mockMvc;

    @Test
    void historySpecIsPublicAndDocumentsResponses() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(HISTORY + ".tags[0]").value("Chat"))
                .andExpect(jsonPath(HISTORY + ".security").doesNotExist())
                .andExpect(jsonPath(HISTORY + ".parameters[*].name",
                        Matchers.containsInAnyOrder("broadcastId", "before", "after", "from", "size")))
                .andExpect(jsonPath(HISTORY + ".parameters[?(@.name == 'from')].required").value(false))
                .andExpect(jsonPath(HISTORY + ".parameters[?(@.name == 'from')].schema.format").value("date-time"))
                .andExpect(jsonPath(HISTORY + ".responses['200']").exists())
                .andExpect(jsonPath(HISTORY + ".responses['400']" + PROBLEM).value(PROBLEM_REF))
                .andExpect(jsonPath(HISTORY + ".responses['400'].description",
                        Matchers.containsString("COMMON_INVALID_INPUT")))
                .andExpect(jsonPath(HISTORY + ".responses['404']" + PROBLEM).value(PROBLEM_REF))
                .andExpect(jsonPath(HISTORY + ".responses['404'].description",
                        Matchers.containsString("BROADCAST_NOT_FOUND")))
                .andExpect(jsonPath(HISTORY + ".responses['500']" + PROBLEM).value(PROBLEM_REF))
                .andExpect(jsonPath(HISTORY + ".responses['500'].description",
                        Matchers.containsString("COMMON_INTERNAL_ERROR")))
                .andExpect(jsonPath(HISTORY + ".responses['503']" + PROBLEM).value(PROBLEM_REF))
                .andExpect(jsonPath(HISTORY + ".responses['503'].description",
                        Matchers.containsString("CHAT_HISTORY_BUSY")));
    }

    @Test
    void deleteSpecRequiresCookieAndCsrfAndDocumentsResponses() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(DELETE + ".tags[0]").value("Chat"))
                .andExpect(jsonPath(DELETE + ".security", Matchers.hasSize(1))) // 원소 하나 = "쿠키 그리고 CSRF"
                .andExpect(jsonPath(DELETE + ".security[0].keys()", Matchers.containsInAnyOrder(
                        OpenApiConfig.ACCESS_TOKEN_COOKIE_SCHEME, OpenApiConfig.CSRF_HEADER_SCHEME)))
                .andExpect(jsonPath(DELETE + ".parameters[*].name",
                        Matchers.containsInAnyOrder("broadcastId", "messageId")))
                .andExpect(jsonPath(DELETE + ".responses.keys()",
                        Matchers.containsInAnyOrder("204", "400", "401", "403", "404", "503")))
                .andExpect(jsonPath(DELETE + ".responses['204'].content").doesNotExist())
                .andExpect(jsonPath(DELETE + ".responses['400']" + PROBLEM).value(PROBLEM_REF))
                .andExpect(jsonPath(DELETE + ".responses['400'].description",
                        Matchers.containsString("COMMON_INVALID_INPUT")))
                .andExpect(jsonPath(DELETE + ".responses['401']" + PROBLEM).value(PROBLEM_REF))
                .andExpect(jsonPath(DELETE + ".responses['401'].description",
                        Matchers.containsString("AUTH_UNAUTHENTICATED")))
                .andExpect(jsonPath(DELETE + ".responses['403']" + PROBLEM).value(PROBLEM_REF))
                .andExpect(jsonPath(DELETE + ".responses['403'].description", Matchers.allOf(
                        Matchers.containsString("AUTH_ACCESS_DENIED"), Matchers.containsString("AUTH_CSRF_INVALID"))))
                .andExpect(jsonPath(DELETE + ".responses['404']" + PROBLEM).value(PROBLEM_REF))
                .andExpect(jsonPath(DELETE + ".responses['404'].description", Matchers.allOf(
                        Matchers.containsString("BROADCAST_NOT_FOUND"),
                        Matchers.containsString("CHAT_MESSAGE_NOT_FOUND"))))
                .andExpect(jsonPath(DELETE + ".responses['503']" + PROBLEM).value(PROBLEM_REF))
                .andExpect(jsonPath(DELETE + ".responses['503'].description",
                        Matchers.containsString("AUTH_SESSION_STORE_UNAVAILABLE")));
    }

    @Test
    void historySchemaMatchesResponseFields() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(RESPONSE + ".items").exists())
                .andExpect(jsonPath(RESPONSE + ".nextCursor").exists())
                .andExpect(jsonPath(RESPONSE + ".hasNext").exists())
                .andExpect(jsonPath(RESPONSE + ".keys()", Matchers.hasSize(3)))
                .andExpect(jsonPath(ITEM + ".keys()", Matchers.containsInAnyOrder("messageId", "broadcastId",
                        "senderId", "senderNickname", "messageType", "content", "donationAmount", "createdAt")))
                .andExpect(jsonPath(ITEM + ".messageType.enum", Matchers.containsInAnyOrder("TEXT", "DONATION")))
                .andExpect(jsonPath("$.components.schemas.ChatMessageResponse.required", Matchers.hasItem("senderId")))
                .andExpect(jsonPath(ITEM + ".senderId.type", Matchers.containsInAnyOrder("integer", "null")))
                .andExpect(jsonPath(ITEM + ".content.type", Matchers.containsInAnyOrder("string", "null")))
                .andExpect(jsonPath(ITEM + ".donationAmount.type", Matchers.containsInAnyOrder("integer", "null")));
    }

    @Test
    void connectionsSpecIsPublicAndDocumentsResponses() throws Exception { // CH-D047
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(CONNECTIONS + ".tags[0]").value("Chat"))
                .andExpect(jsonPath(CONNECTIONS + ".security").doesNotExist())
                .andExpect(jsonPath(CONNECTIONS + ".parameters[*].name", Matchers.contains("broadcastId")))
                .andExpect(jsonPath(CONNECTIONS + ".responses.keys()",
                        Matchers.containsInAnyOrder("200", "400", "404")))
                .andExpect(jsonPath(CONNECTIONS + ".responses['400']" + PROBLEM).value(PROBLEM_REF))
                .andExpect(jsonPath(CONNECTIONS + ".responses['400'].description",
                        Matchers.containsString("COMMON_INVALID_INPUT")))
                .andExpect(jsonPath(CONNECTIONS + ".responses['404']" + PROBLEM).value(PROBLEM_REF))
                .andExpect(jsonPath(CONNECTIONS + ".responses['404'].description",
                        Matchers.containsString("BROADCAST_NOT_FOUND")))
                .andExpect(jsonPath("$.components.schemas.ChatConnectionCountResponse.properties.keys()",
                        Matchers.containsInAnyOrder("broadcastId", "connectionCount")));
    }
}
