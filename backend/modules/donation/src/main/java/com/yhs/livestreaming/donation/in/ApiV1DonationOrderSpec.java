package com.yhs.livestreaming.donation.in;

import com.yhs.livestreaming.donation.in.dto.DonationConfirmRequest;
import com.yhs.livestreaming.donation.in.dto.DonationOrderCreateRequest;
import com.yhs.livestreaming.donation.in.dto.DonationOrderResponse;
import com.yhs.livestreaming.global.auth.AuthenticatedMember;
import com.yhs.livestreaming.global.openapi.OpenApiConfig;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/** 후원 주문 API의 Swagger Spec(G-D008). 문서와 실제 응답이 같은지는 app 통합 테스트로 확인한다. */
@Tag(name = "Donation", description = "방송 후원")
public interface ApiV1DonationOrderSpec {

    String PROBLEM_DETAIL_REF = "#/components/schemas/ProblemDetail";
    String PROBLEM_JSON = "application/problem+json";

    // 두 요구사항은 애너테이션만으로는 "또는"으로 나가므로 DonationOpenApiConfig가 "쿠키 그리고 CSRF" 하나로 합친다
    @Operation(summary = "후원 주문 생성",
            description = "로그인한 활성 회원이 방송 중(LIVE)인 다른 회원의 방송에 후원 주문을 만든다. 결제는 아직 일어나지 않는다. 후원자는 인증 정보, "
                    + "수신자는 방송 소유자로 정하고 요청 본문에 받지 않는다. 같은 clientRequestId로 같은 내용을 다시 보내면 방송이 끝났거나 주문이 "
                    + "만료·취소됐어도 기존 주문을 200으로 돌려주고 새로 만들지 않는다. 회원마다 정해진 시간 동안 생성 요청 수를 제한한다"
                    + "(다시 보낸 요청과 거부된 요청도 센다).",
            security = {@SecurityRequirement(name = OpenApiConfig.ACCESS_TOKEN_COOKIE_SCHEME),
                    @SecurityRequirement(name = OpenApiConfig.CSRF_HEADER_SCHEME)})
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "새로 만든 주문",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = DonationOrderResponse.class))),
            @ApiResponse(responseCode = "200", description = "같은 요청으로 이미 만든 주문",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = DonationOrderResponse.class))),
            @ApiResponse(responseCode = "400", description = "필수 값 없음·금액 범위 위반·메시지 규칙 위반(code=COMMON_INVALID_INPUT, "
                    + "errors[]) 또는 본문 없음·JSON 오류·정수가 아닌 ID나 금액·UUID가 아닌 clientRequestId(code=COMMON_BAD_REQUEST)",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "401", description = "인증 없음·세션 만료 또는 회원을 찾을 수 없음. code=AUTH_UNAUTHENTICATED",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "403", description = "활성 회원이 아님(AUTH_ACCESS_DENIED) 또는 CSRF 실패(AUTH_CSRF_INVALID)",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "404", description = "없는 방송 또는 삭제된 방송. code=BROADCAST_NOT_FOUND",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "409", description = "expectedMemberId가 로그인한 회원과 다름(MEMBER_EXPECTED_MEMBER_MISMATCH), "
                    + "같은 clientRequestId로 다른 내용(DONATION_REQUEST_ID_CONFLICT), 방송 중이 아님(DONATION_BROADCAST_NOT_LIVE), "
                    + "본인 방송(DONATION_SELF_NOT_ALLOWED), 수신자가 후원을 받을 수 없음(DONATION_RECIPIENT_UNAVAILABLE)",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "429", description = "생성 요청이 너무 많음. code=COMMON_TOO_MANY_REQUESTS",
                    headers = @Header(name = "Retry-After", description = "다시 시도할 수 있을 때까지 초"),
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "500", description = "저장 장애 등 서버 오류. 저장 여부를 모르면 같은 clientRequestId로 다시 보낸다. "
                    + "code=COMMON_INTERNAL_ERROR",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "503", description = "요청 제한 저장소 장애(COMMON_RATE_LIMIT_UNAVAILABLE) 또는 로그인 세션 저장소 "
                    + "장애(AUTH_SESSION_STORE_UNAVAILABLE)",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    })
    ResponseEntity<DonationOrderResponse> createOrder(@Parameter(hidden = true) AuthenticatedMember me,
                                                      DonationOrderCreateRequest request);

    @Operation(summary = "내 후원 주문 조회",
            description = "후원자가 자신의 주문을 조회한다. 결제 가능 시간이 지난 PENDING은 EXPIRED로 준다.",
            security = @SecurityRequirement(name = OpenApiConfig.ACCESS_TOKEN_COOKIE_SCHEME))
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "후원 주문",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = DonationOrderResponse.class))),
            @ApiResponse(responseCode = "401", description = "인증 없음·세션 만료. code=AUTH_UNAUTHENTICATED",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "404", description = "없는 주문·다른 회원의 주문·형식이 틀린 주문 ID. code=DONATION_ORDER_NOT_FOUND",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "500", description = "서버 오류. code=COMMON_INTERNAL_ERROR",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "503", description = "로그인 세션 저장소 장애. code=AUTH_SESSION_STORE_UNAVAILABLE",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    })
    DonationOrderResponse getOrder(@Parameter(description = "주문 ID", schema = @Schema(type = "string", format = "uuid"))
                                   String orderId, @Parameter(hidden = true) AuthenticatedMember me);

    @Operation(summary = "결제 포기",
            description = "후원자가 결제하지 않은 자신의 주문을 취소한다. 결제 가능 시간이 남은 PENDING만 취소되고, 이미 취소한 주문은 그대로 돌려준다. "
                    + "결제가 끝난 후원의 환불이 아니다.",
            security = {@SecurityRequirement(name = OpenApiConfig.ACCESS_TOKEN_COOKIE_SCHEME),
                    @SecurityRequirement(name = OpenApiConfig.CSRF_HEADER_SCHEME)})
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "취소된 주문(이미 취소한 주문 포함)",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = DonationOrderResponse.class))),
            @ApiResponse(responseCode = "401", description = "인증 없음·세션 만료. code=AUTH_UNAUTHENTICATED",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "403", description = "CSRF 실패. code=AUTH_CSRF_INVALID",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "404", description = "없는 주문·다른 회원의 주문·형식이 틀린 주문 ID. code=DONATION_ORDER_NOT_FOUND",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "409", description = "만료됐거나 결제가 진행·종결된 주문. code=DONATION_ORDER_NOT_CANCELABLE",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "500", description = "서버 오류. code=COMMON_INTERNAL_ERROR",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "503", description = "로그인 세션 저장소 장애. code=AUTH_SESSION_STORE_UNAVAILABLE",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    })
    DonationOrderResponse cancelOrder(@Parameter(description = "주문 ID", schema = @Schema(type = "string", format = "uuid"))
                                      String orderId, @Parameter(hidden = true) AuthenticatedMember me);

    @Operation(summary = "결제 승인",
            description = "결제창에서 인증을 마친 후원자가 자신의 주문을 결제하고 후원을 확정한다. 결제 금액은 서버에 저장된 주문 금액이다. 같은 요청을 다시 "
                    + "보내도 결제와 후원은 한 번만 일어난다. 결제사 응답을 기다리므로 1분 넘게 걸릴 수 있다. 주문을 만든 뒤 방송이 끝났어도 승인한다.",
            security = {@SecurityRequirement(name = OpenApiConfig.ACCESS_TOKEN_COOKIE_SCHEME),
                    @SecurityRequirement(name = OpenApiConfig.CSRF_HEADER_SCHEME)})
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "후원 확정(COMPLETED). 이미 확정된 주문의 재요청 포함",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = DonationOrderResponse.class))),
            @ApiResponse(responseCode = "202", description = "결제 결과를 아직 확정하지 못했다(APPROVING·UNKNOWN). 이미 결제됐을 수 있으므로 새 주문을 "
                    + "만들거나 승인을 다시 요청하지 말고 기존 주문 조회로 결과를 확인한다. APPROVING은 마지막으로 확인된 상태이며, 결과 저장에 실패한 "
                    + "경우 실제 상태와 다를 수 있다",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = DonationOrderResponse.class))),
            @ApiResponse(responseCode = "400", description = "paymentKey나 amount가 없음·paymentKey 형식 위반(code=COMMON_INVALID_INPUT, "
                    + "errors[]) 또는 본문 없음·JSON 오류·정수가 아닌 amount(code=COMMON_BAD_REQUEST)",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "401", description = "인증 없음·세션 만료. code=AUTH_UNAUTHENTICATED",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "403", description = "CSRF 실패. code=AUTH_CSRF_INVALID",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "404", description = "없는 주문·다른 회원의 주문·형식이 틀린 주문 ID. code=DONATION_ORDER_NOT_FOUND",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "409", description = "주문과 다른 금액(DONATION_AMOUNT_MISMATCH), 주문에 저장된 것과 다른 "
                    + "paymentKey(DONATION_PAYMENT_KEY_MISMATCH), 결제 거절(DONATION_PAYMENT_REJECTED), 취소·만료·환불된 주문"
                    + "(DONATION_ORDER_NOT_CONFIRMABLE), 다른 주문에 이미 쓴 paymentKey(DONATION_PAYMENT_KEY_MISMATCH). 적은 순서대로 판정한다",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "500", description = "결제를 요청하기 전의 저장 장애 등 서버 오류. code=COMMON_INTERNAL_ERROR",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "503", description = "로그인 세션 저장소 장애. code=AUTH_SESSION_STORE_UNAVAILABLE",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    })
    ResponseEntity<DonationOrderResponse> confirmOrder(
            @Parameter(description = "주문 ID", schema = @Schema(type = "string", format = "uuid")) String orderId,
            @Parameter(hidden = true) AuthenticatedMember me, DonationConfirmRequest request);
}
