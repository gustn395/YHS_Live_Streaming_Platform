package testsupport;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 예상 memberId가 없거나 형식이 틀린 JSON 본문과 기대 오류 코드(G-D026 (6)). 값은 Long 범위의 JSON 정수만 받는다.
 * 빈 객체({@code {}})는 필드가 없는 지금 클라이언트의 요청이다.
 */
public final class ExpectedMemberBodies {

    public static final String INVALID = "COMMON_INVALID_INPUT";
    public static final String UNREADABLE = "COMMON_BAD_REQUEST";

    private ExpectedMemberBodies() {
    }

    /** 본문 → 기대 오류 코드. 키는 예상 memberId만 담은 JSON이다. */
    public static Map<String, String> malformed(long me) {
        Map<String, String> bodies = new LinkedHashMap<>();
        bodies.put("", UNREADABLE);
        bodies.put("{", UNREADABLE);
        bodies.put("{}", INVALID);
        bodies.put("{\"expectedMemberId\":null}", INVALID);
        bodies.put("{\"expectedMemberId\":0}", INVALID);
        bodies.put("{\"expectedMemberId\":-1}", INVALID);
        bodies.put("{\"expectedMemberId\":\"" + me + "\"}", UNREADABLE);
        bodies.put("{\"expectedMemberId\":" + me + ".0}", UNREADABLE);
        bodies.put("{\"expectedMemberId\":" + me + ".5}", UNREADABLE);
        bodies.put("{\"expectedMemberId\":" + me + "e0}", UNREADABLE);
        bodies.put("{\"expectedMemberId\":true}", UNREADABLE);
        bodies.put("{\"expectedMemberId\":9223372036854775808}", UNREADABLE);
        bodies.put("{\"expectedMemberId\":[" + me + "]}", UNREADABLE);
        return bodies;
    }

    /**
     * {@link #malformed(long)}의 JSON 객체 본문 앞에 다른 정상 필드를 넣는다. 예: {@code malformed(me, "\"title\":\"제목\"")}.
     * 빈 본문과 깨진 JSON은 그대로 둔다.
     */
    public static Map<String, String> malformed(long me, String otherFields) {
        Map<String, String> bodies = new LinkedHashMap<>();
        malformed(me).forEach((body, code) -> bodies.put(withFields(body, otherFields), code));
        return bodies;
    }

    private static String withFields(String body, String otherFields) {
        if ("{}".equals(body)) {
            return "{" + otherFields + "}";
        }
        return body.startsWith("{\"") ? "{" + otherFields + "," + body.substring(1) : body;
    }
}
