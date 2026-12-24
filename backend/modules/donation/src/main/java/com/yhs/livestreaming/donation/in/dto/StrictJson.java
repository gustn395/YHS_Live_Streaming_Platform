package com.yhs.livestreaming.donation.in.dto;

import java.math.BigInteger;

/** 계약과 같은 JSON 타입만 받는 변환. 기본 역직렬화가 다른 타입을 조용히 바꾸는 것을 막는다. 맞지 않으면 역직렬화 오류(400)가 된다. */
final class StrictJson {

    private StrictJson() {
    }

    /**
     * Long 범위의 JSON 정수만 받는다. 기본 역직렬화는 {@code "1"}·{@code 1.5}·{@code 1e0}도 Long으로 바꾸므로 원시 값을 받아 정수로 읽힌 경우만
     * 통과시킨다. null(필드 없음 포함)은 다음 단계가 판정한다.
     */
    static Long integer(String field, Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof Integer || raw instanceof Long) {
            return ((Number) raw).longValue();
        }
        throw new IllegalArgumentException(field + " must be a JSON integer");
    }

    /** Long보다 큰 정수도 형식은 맞는 금액이다. 허용 범위 밖인 Long 끝값으로 바꿔 금액 오류로 판정되게 한다. */
    static Long amount(Object raw) {
        if (raw instanceof BigInteger big) {
            return big.signum() < 0 ? Long.MIN_VALUE : Long.MAX_VALUE;
        }
        return integer("amount", raw);
    }

    /** JSON 문자열만 받는다. 기본 역직렬화는 {@code 123}·{@code true}도 문자열로 바꾼다. */
    static String text(String field, Object raw) {
        if (raw == null || raw instanceof String) {
            return (String) raw;
        }
        throw new IllegalArgumentException(field + " must be a JSON string");
    }
}
