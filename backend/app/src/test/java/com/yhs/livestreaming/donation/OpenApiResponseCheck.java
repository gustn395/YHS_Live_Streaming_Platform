package com.yhs.livestreaming.donation;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * 실제 응답을 OpenAPI 문서의 스키마와 비교한다(DN-D064). Donation API의 응답 스키마가 쓰는 규칙만 알고, 모르는 규칙을 만나면 통과시키지 않고 실패한다.
 */
final class OpenApiResponseCheck {

    /** 값을 제한하지 않는 설명용 항목. */
    private static final Set<String> ANNOTATIONS = Set.of("description", "example");
    private static final Set<String> RULES = Set.of("type", "properties", "required", "items", "enum", "format");

    private final Map<String, Object> document;
    private final Set<String> seen = new TreeSet<>();

    OpenApiResponseCheck(String document) {
        this.document = JsonPath.read(document, "$");
    }

    /** 지금까지 비교한 {@code "METHOD 경로 상태"}. */
    Set<String> seen() {
        return seen;
    }

    /** 문서에 있는 {@code "METHOD 경로 상태"} 전부. */
    Set<String> documented(String method, String path) {
        Set<String> all = new TreeSet<>();
        responses(method, path).keySet().forEach(status -> all.add(method + " " + path + " " + status));
        return all;
    }

    void verify(String method, String path, MockHttpServletResponse response) throws Exception {
        String status = Integer.toString(response.getStatus());
        String where = method + " " + path + " " + status;
        assertThat(responses(method, path)).as("문서에 없는 상태 코드: %s", where).containsKey(status);
        Map<String, Object> documented = child(responses(method, path), status);
        String body = response.getContentAsString(StandardCharsets.UTF_8);

        assertThat(problems(documented, response.getContentType(), body)).as("%s%n%s", where, body).isEmpty();
        if (documented.containsKey("headers")) {
            assertThat(response.getHeaderNames()).as(where).containsAll(child(documented, "headers").keySet());
        }
        if (response.getStatus() >= 400) {
            Map<String, Object> problem = JsonPath.read(body, "$");
            assertThat(problem).as(where).containsEntry("status", response.getStatus()).containsKeys("title", "detail", "code");
            assertThat((String) documented.get("description")).as("설명에 없는 오류 코드: %s", where)
                    .contains((String) problem.get("code"));
        }
        seen.add(where);
    }

    /** @return 문서와 다른 점. 없으면 비어 있다 */
    List<String> problems(Map<String, Object> documented, String contentType, String body) {
        Map<String, Object> contents = child(documented, "content");
        List<String> found = new ArrayList<>();
        String type = contents.keySet().stream()
                .filter(candidate -> MediaType.parseMediaType(candidate).includes(MediaType.parseMediaType(contentType)))
                .findFirst().orElse(null);
        if (type == null) {
            return List.of("Content-Type이 문서와 다르다: " + contentType);
        }
        compare("$", child(child(contents, type), "schema"), JsonPath.read(body, "$"), found);
        return found;
    }

    Map<String, Object> response(String method, String path, String status) {
        return child(responses(method, path), status);
    }

    private Map<String, Object> responses(String method, String path) {
        return child(child(child(child(document, "paths"), path), method.toLowerCase()), "responses");
    }

    private void compare(String at, Map<String, Object> schema, Object value, List<String> found) {
        if (schema.containsKey("$ref")) {
            schema.keySet().stream().filter(key -> !key.equals("$ref") && !ANNOTATIONS.contains(key))
                    .forEach(key -> found.add(at + ": $ref 옆에서 비교하지 않는 규칙 " + key));
            String name = ((String) schema.get("$ref")).substring("#/components/schemas/".length());
            compare(at, child(child(child(document, "components"), "schemas"), name), value, found);
            return;
        }
        schema.keySet().stream().filter(key -> !RULES.contains(key) && !ANNOTATIONS.contains(key))
                .forEach(key -> found.add(at + ": 이 검사가 모르는 규칙 " + key));
        List<?> types = schema.get("type") instanceof List<?> several ? several : List.of(String.valueOf(schema.get("type")));
        String actual = typeOf(value);
        if (!types.contains(actual)) {
            found.add(at + ": 타입이 " + types + "가 아니라 " + actual);
            return;
        }
        if (value == null) {
            return;
        }
        if (schema.get("enum") instanceof List<?> allowed && !allowed.contains(value)) {
            found.add(at + ": 문서에 없는 값 " + value);
        }
        if (schema.get("format") instanceof String format && !matches(format, value)) {
            found.add(at + ": " + format + " 형식이 아님");
        }
        if (value instanceof List<?> list) {
            for (int i = 0; i < list.size(); i++) {
                compare(at + "[" + i + "]", child(schema, "items"), list.get(i), found);
            }
        }
        if (value instanceof Map<?, ?> object) {
            compareObject(at, schema, object, found);
        }
    }

    private void compareObject(String at, Map<String, Object> schema, Map<?, ?> object, List<String> found) {
        Map<String, Object> properties = child(schema, "properties");
        if (schema.get("required") instanceof List<?> required) {
            required.stream().filter(name -> !object.containsKey(name)).forEach(name -> found.add(at + ": 필수 필드 없음 " + name));
        }
        object.forEach((name, value) -> {
            if (properties.containsKey(name)) {
                compare(at + "." + name, child(properties, (String) name), value, found);
            } else {
                found.add(at + ": 문서에 없는 필드 " + name);
            }
        });
    }

    private static String typeOf(Object value) {
        if (value == null) {
            return "null";
        }
        if (value instanceof String) {
            return "string";
        }
        if (value instanceof Boolean) {
            return "boolean";
        }
        if (value instanceof Integer || value instanceof Long) {
            return "integer";
        }
        if (value instanceof Number) {
            return "number";
        }
        return value instanceof List<?> ? "array" : "object";
    }

    private static boolean matches(String format, Object value) {
        try {
            return switch (format) {
                case "int64" -> true;
                case "int32" -> value instanceof Integer;
                case "uuid" -> UUID.fromString((String) value).toString().equals(value);
                case "date-time" -> OffsetDateTime.parse((String) value) != null;
                default -> false;
            };
        } catch (IllegalArgumentException | DateTimeParseException ex) {
            return false;
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> child(Map<String, Object> parent, String name) {
        assertThat(parent).as("OpenAPI 문서").containsKey(name);
        return (Map<String, Object>) parent.get(name);
    }
}
