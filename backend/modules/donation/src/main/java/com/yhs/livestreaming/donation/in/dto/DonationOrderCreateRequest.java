package com.yhs.livestreaming.donation.in.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.yhs.livestreaming.donation.app.DonationOrderCommand;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigInteger;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 후원 주문 생성 요청(DN-D024). 후원자는 인증 주체, 수신자는 방송 소유자로만 정하므로 두 필드를 두지 않는다.
 *
 * <p>검증 애너테이션은 {@code expectedMemberId}에만 붙인다. 나머지를 여기서 검증하면 입력 오류가 회원 불일치보다 먼저 나가 판정 순서(DN-D024 (3))가
 * 깨진다. JSON 형식이 맞지 않는 값은 역직렬화 오류(400 {@code COMMON_BAD_REQUEST})다.
 */
@Schema(description = "후원 주문 생성 요청")
public record DonationOrderCreateRequest(
        @Schema(description = "방송 ID", example = "10", requiredMode = Schema.RequiredMode.REQUIRED)
        Long broadcastId,
        @Schema(description = "후원 금액(원, 정수)", example = "5000", minimum = "1000", maximum = "1000000",
                requiredMode = Schema.RequiredMode.REQUIRED)
        Long amount,
        @Schema(description = "후원 메시지(선택). 앞뒤 공백을 지운 뒤 300자(유니코드 문자 기준) 이하. 개행·탭 등 제어 문자는 불가. "
                + "공백·서식 문자만 있으면 메시지가 없는 것으로 본다", example = "방송 잘 보고 있어요!", nullable = true)
        String message,
        @Schema(description = "주문 시도마다 클라이언트가 만드는 UUID. 같은 시도를 다시 보낼 때는 같은 값을 쓴다",
                example = "0b9f8a1e-7c55-4d0e-9a8f-1c2d3e4f5a6b", requiredMode = Schema.RequiredMode.REQUIRED)
        UUID clientRequestId,
        @Schema(description = "화면이 보여 준 회원 ID(로그인한 회원과 같아야 한다). 비교에만 쓰고 후원자를 정하지 않는다", example = "1",
                requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull @Positive
        Long expectedMemberId) {

    private static final Pattern CANONICAL_UUID =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    @JsonCreator
    static DonationOrderCreateRequest fromJson(@JsonProperty("broadcastId") Object broadcastId,
                                               @JsonProperty("amount") Object amount,
                                               @JsonProperty("message") Object message,
                                               @JsonProperty("clientRequestId") Object clientRequestId,
                                               @JsonProperty("expectedMemberId") Object expectedMemberId) {
        return new DonationOrderCreateRequest(strictLong("broadcastId", broadcastId), strictAmount(amount), strictText(message),
                strictUuid(clientRequestId), strictLong("expectedMemberId", expectedMemberId));
    }

    public DonationOrderCommand toCommand(long donorId) {
        return new DonationOrderCommand(donorId, expectedMemberId, broadcastId, amount, message, clientRequestId);
    }

    /**
     * Long 범위의 JSON 정수만 받는다. 기본 역직렬화는 {@code "1"}·{@code 1.5}·{@code 1e0}도 Long으로 바꾸므로 원시 값을 받아 정수로 읽힌 경우만
     * 통과시킨다. null(필드 없음 포함)은 다음 단계가 판정한다.
     */
    private static Long strictLong(String field, Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof Integer || raw instanceof Long) {
            return ((Number) raw).longValue();
        }
        throw new IllegalArgumentException(field + " must be a JSON integer");
    }

    /** Long보다 큰 정수도 형식은 맞는 금액이다. 허용 범위 밖인 Long 끝값으로 바꿔 금액 오류({@code errors[]})로 판정되게 한다. */
    private static Long strictAmount(Object raw) {
        if (raw instanceof BigInteger big) {
            return big.signum() < 0 ? Long.MIN_VALUE : Long.MAX_VALUE;
        }
        return strictLong("amount", raw);
    }

    /** JSON 문자열만 받는다. 기본 역직렬화는 {@code 123}·{@code true}도 문자열로 바꿔 저장되게 한다. */
    private static String strictText(Object raw) {
        if (raw == null || raw instanceof String) {
            return (String) raw;
        }
        throw new IllegalArgumentException("message must be a JSON string");
    }

    /** 표준 36자 표기만 받는다. {@code UUID.fromString}은 {@code 1-1-1-1-1}도 받아들인다. */
    private static UUID strictUuid(Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof String text && CANONICAL_UUID.matcher(text).matches()) {
            return UUID.fromString(text);
        }
        throw new IllegalArgumentException("clientRequestId must be a UUID string");
    }
}
