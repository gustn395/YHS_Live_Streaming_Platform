package com.yhs.livestreaming.donation.in;

import com.yhs.livestreaming.donation.in.dto.DonationSummaryResponse;
import com.yhs.livestreaming.donation.in.dto.PublicDonationPageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;

/** 공개 후원 조회 API의 Swagger Spec(G-D008). 문서와 실제 응답이 같은지는 app 통합 테스트로 확인한다. */
@Tag(name = "Donation", description = "방송 후원")
public interface ApiV1PublicDonationSpec {

    String PROBLEM_DETAIL_REF = "#/components/schemas/ProblemDetail";
    String PROBLEM_JSON = "application/problem+json";

    @Operation(summary = "방송별 후원 목록 조회",
            description = "누구나 조회할 수 있다. 확정된 후원을 최신순으로 주고, 환불되거나 부분 취소된 후원은 뺀다. 응답의 nextCursor를 다음 요청의 "
                    + "cursor로 넘기면 이어지는 페이지를 받는다. 페이지마다 따로 조회하므로 그 사이의 변경이 반영된다. 새 후원이 들어와도 이미 받은 "
                    + "후원은 다시 나오지 않으며, 새 후원은 처음부터 다시 조회해야 보인다. 전체 건수는 합계 조회로 확인한다.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "후원 목록 한 페이지. 후원이 없으면 빈 목록"),
            @ApiResponse(responseCode = "400", description = "cursor가 빈 값이거나 올바르지 않음, size가 범위 밖·빈 값·숫자가 아님, 방송 ID가 "
                    + "범위 밖. code=COMMON_INVALID_INPUT",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "404", description = "없는 방송 또는 삭제된 방송. code=BROADCAST_NOT_FOUND",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "500", description = "회원 조회 장애 등 서버 오류. code=COMMON_INTERNAL_ERROR",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    })
    PublicDonationPageResponse listDonations(
            @Parameter(description = "방송 ID", example = "10") long broadcastId,
            @Parameter(description = "앞 페이지의 nextCursor(선택). 없으면 최신부터이고 빈 값은 거부한다",
                    example = "djE6MTc5ODE4NTYwMDEyMzQ1NjoxMDA") String cursor,
            @Parameter(description = "페이지 크기(1~100, 기본 20)", example = "20") Integer size);

    @Operation(summary = "방송별 후원 합계 조회",
            description = "누구나 조회할 수 있다. 목록과 같은 기준의 후원을 모두 더한 금액과 건수다. 목록과 따로 조회하므로 그 사이의 변경으로 잠시 다를 수 "
                    + "있다.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "후원 합계. 후원이 없으면 둘 다 0"),
            @ApiResponse(responseCode = "400", description = "방송 ID가 범위 밖. code=COMMON_INVALID_INPUT",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "404", description = "없는 방송 또는 삭제된 방송. code=BROADCAST_NOT_FOUND",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "500", description = "서버 오류. code=COMMON_INTERNAL_ERROR",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "503", description = "동시에 처리하는 합계 조회가 한도에 참. 잠시 뒤 다시 요청 가능. "
                    + "code=DONATION_SUMMARY_BUSY",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    })
    DonationSummaryResponse summarizeDonations(@Parameter(description = "방송 ID", example = "10") long broadcastId);
}
