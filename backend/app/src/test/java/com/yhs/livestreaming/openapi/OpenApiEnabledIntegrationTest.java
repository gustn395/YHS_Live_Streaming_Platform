package com.yhs.livestreaming.openapi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import testsupport.AppIntegrationTest;

/**
 * GL-T008: 개발·테스트처럼 springdoc을 켠 환경에서는 OpenAPI 문서와 Swagger UI를 인증 없이 볼 수 있고, 문서에 공통 오류
 * 스키마(ProblemDetail + code + errors)가 들어 있다(G-D008).
 */
@SpringBootTest(properties = {"springdoc.api-docs.enabled=true", "springdoc.swagger-ui.enabled=true"})
@AutoConfigureMockMvc
@AppIntegrationTest
class OpenApiEnabledIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void apiDocsArePublicAndContainCommonErrorSchema() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.components.schemas.ProblemDetail.properties.code").exists())
                .andExpect(jsonPath("$.components.schemas.ProblemDetail.properties.errors").exists())
                .andExpect(jsonPath("$.components.schemas.ProblemDetail.properties.status").exists());
    }

    @Test
    void swaggerUiIsPublic() throws Exception {
        mockMvc.perform(get("/swagger-ui/index.html"))
                .andExpect(status().isOk());
    }

    /**
     * RF-D021: 응답 DTO는 null 값도 키를 넣어 보내므로(Jackson 기본, 응답 DTO에 null 제외 설정 없음) 응답 스키마의 모든 속성은
     * required다. null이 올 수 있는지(nullable)는 이 규칙과 따로 필드마다 표시하고, 모듈 OpenAPI 테스트가 대표 사례를 본다.
     */
    @Test
    void everyResponseSchemaListsAllPropertiesAsRequired() throws Exception {
        String docs = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        Map<String, Map<String, Object>> schemas = JsonPath.read(docs, "$.components.schemas");

        List<String> missing = new ArrayList<>();
        schemas.forEach((name, schema) -> {
            if (!name.endsWith("Response")) {
                return;
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> properties = (Map<String, Object>) schema.getOrDefault("properties", Map.of());
            @SuppressWarnings("unchecked")
            List<String> required = (List<String>) schema.getOrDefault("required", List.of());
            properties.keySet().stream().filter(p -> !required.contains(p)).forEach(p -> missing.add(name + "." + p));
        });
        assertThat(schemas.keySet()).as("응답 스키마가 있어야 검사가 의미 있다").anyMatch(n -> n.endsWith("Response"));
        assertThat(missing).as("required가 빠진 응답 속성").isEmpty();
    }
}
