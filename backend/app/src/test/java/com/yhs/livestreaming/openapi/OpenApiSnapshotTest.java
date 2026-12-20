package com.yhs.livestreaming.openapi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import testsupport.AppIntegrationTest;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * RF-D020 (1)·(3): 실제 springdoc 명세와 커밋된 스냅샷({@code docs/api/openapi.json})이 같아야 한다.
 *
 * <p>기본 실행은 스냅샷을 읽기만 하고 바꾸지 않는다. 갱신은 {@code ./gradlew :app:openApiSnapshot}(시스템 속성
 * {@code openapi.snapshot.update=true})만 한다. 쓰기·비교 모두 {@link #canonical(String)}로 객체 키를 정렬하고 들여쓰기를
 * 맞춘다(재현성). 배열 순서와 값은 바꾸지 않는다(비의미적 차이만 정규화). springdoc 출력 설정
 * {@code writer-with-order-by-keys}에 기대지 않는 이유: springdoc 3.1.1은 swagger-core의 JVM 공용 매퍼({@code Json31.mapper()})를
 * 써서 같은 JVM의 다른 Spring 문맥(다른 OpenAPI 테스트)과 출력 설정을 나눠 갖는다. 함께 실행한 테스트에 따라 키 순서가 바뀌었다.
 * springdoc은 이 테스트 안에서만 켠다. 기본·운영 비활성(G-D008)은 그대로다.
 */
@SpringBootTest(properties = "springdoc.api-docs.enabled=true")
@AutoConfigureMockMvc
@AppIntegrationTest
class OpenApiSnapshotTest {

    static final String SNAPSHOT_PROPERTY = "openapi.snapshot.file";
    static final String UPDATE_PROPERTY = "openapi.snapshot.update";

    @Autowired
    private MockMvc mockMvc;

    @Test
    void springdocSpecMatchesCommittedSnapshot() throws Exception {
        String actual = canonical(mockMvc.perform(get("/v3/api-docs"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(actual).as("springdoc 명세").startsWith("{");
        Path snapshot = snapshotPath();

        if (Boolean.getBoolean(UPDATE_PROPERTY)) {
            Files.createDirectories(snapshot.getParent());
            Files.writeString(snapshot, actual, StandardCharsets.UTF_8);
            return;
        }
        if (!Files.exists(snapshot)) {
            fail("OpenAPI 스냅샷이 없다: %s. ./gradlew :app:openApiSnapshot 으로 만든다(docs/api/README.md)", snapshot);
        }
        String expected = Files.readString(snapshot, StandardCharsets.UTF_8).replace("\r\n", "\n");
        if (!expected.equals(actual)) {
            fail("OpenAPI 명세가 스냅샷과 다르다(%s). 계약 변경이면 ./gradlew :app:openApiSnapshot 으로 갱신하고 FE 생성 타입도 "
                    + "다시 만든다(docs/api/README.md). 첫 차이: %s", snapshot, firstDifference(expected, actual));
        }
    }

    private static Path snapshotPath() {
        String file = System.getProperty(SNAPSHOT_PROPERTY);
        if (file == null || file.isBlank()) {
            fail("시스템 속성 %s가 없다. Gradle test 태스크로 실행한다", SNAPSHOT_PROPERTY);
        }
        return Path.of(file);
    }

    private static final ObjectMapper CANONICAL = JsonMapper.builder()
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .enable(SerializationFeature.INDENT_OUTPUT)
            .build();

    /** 객체 키를 정렬하고 들여쓰기·줄바꿈(LF, 끝 줄바꿈 1개)을 맞춘다. 배열 순서와 값은 그대로다. */
    static String canonical(String json) {
        Object tree = CANONICAL.readValue(json, Object.class);
        return CANONICAL.writeValueAsString(tree).replace("\r\n", "\n").stripTrailing() + "\n";
    }

    private static String firstDifference(String expected, String actual) {
        String[] e = expected.split("\n", -1);
        String[] a = actual.split("\n", -1);
        for (int i = 0; i < Math.max(e.length, a.length); i++) {
            String el = i < e.length ? e[i] : "<없음>";
            String al = i < a.length ? a[i] : "<없음>";
            if (!el.equals(al)) {
                return "%d번째 줄 스냅샷=[%s] 실제=[%s]".formatted(i + 1, el.strip(), al.strip());
            }
        }
        return "없음";
    }

    /** 정규화는 객체 키 순서와 공백만 바꾼다. 배열 순서·값은 그대로다(springdoc 출력 정렬이 같은 JVM의 다른 문맥에 따라 풀리는 문제 대비). */
    @Test
    void canonicalSortsObjectKeysOnlyAndKeepsArrayOrder() {
        String a = canonical("{\"b\":1,\"a\":{\"y\":[3,1,2],\"x\":null}}");
        String b = canonical("{ \"a\" : { \"x\" : null, \"y\" : [ 3, 1, 2 ] }, \"b\" : 1 }");
        assertThat(a).isEqualTo(b);
        assertThat(a.indexOf("\"a\"")).isLessThan(a.indexOf("\"b\""));
        assertThat(a.replaceAll("\\s", "")).contains("[3,1,2]").contains("\"x\":null");
        assertThat(canonical("[2,1]").replaceAll("\\s", "")).isEqualTo("[2,1]");
    }
}
