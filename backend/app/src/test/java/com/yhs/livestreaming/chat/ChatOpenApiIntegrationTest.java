package com.yhs.livestreaming.chat;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import testsupport.AppIntegrationTest;

/**
 * CH-T035(CH-W03 몫): 기록 조회 Spec이 공개이고 실제 응답(200·400·404·500, ChatHistoryApiIntegrationTest)과 같은 형식·코드를
 * 문서화한다(G-D008).
 */
@SpringBootTest(properties = {"springdoc.api-docs.enabled=true", "springdoc.swagger-ui.enabled=true"})
@AutoConfigureMockMvc
@AppIntegrationTest
class ChatOpenApiIntegrationTest {

    private static final String HISTORY = "$.paths['/api/v1/broadcasts/{broadcastId}/chats'].get";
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
                        Matchers.containsInAnyOrder("broadcastId", "before", "size")))
                .andExpect(jsonPath(HISTORY + ".responses['200']").exists())
                .andExpect(jsonPath(HISTORY + ".responses['400']" + PROBLEM).value(PROBLEM_REF))
                .andExpect(jsonPath(HISTORY + ".responses['400'].description",
                        Matchers.containsString("COMMON_INVALID_INPUT")))
                .andExpect(jsonPath(HISTORY + ".responses['404']" + PROBLEM).value(PROBLEM_REF))
                .andExpect(jsonPath(HISTORY + ".responses['404'].description",
                        Matchers.containsString("BROADCAST_NOT_FOUND")))
                .andExpect(jsonPath(HISTORY + ".responses['500']" + PROBLEM).value(PROBLEM_REF))
                .andExpect(jsonPath(HISTORY + ".responses['500'].description",
                        Matchers.containsString("COMMON_INTERNAL_ERROR")));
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
                        "senderId", "senderNickname", "messageType", "content", "createdAt")));
    }
}
