package com.yhs.livestreaming.comment.in;

import com.yhs.livestreaming.comment.in.dto.CommentCreateRequest;
import com.yhs.livestreaming.comment.in.dto.CommentPageResponse;
import com.yhs.livestreaming.comment.in.dto.CommentResponse;
import com.yhs.livestreaming.global.auth.AuthenticatedMember;
import com.yhs.livestreaming.global.openapi.OpenApiConfig;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/** 댓글 API의 Swagger Spec(원문 4.4, G-D008). 문서와 실제 응답이 같은지는 app 통합 테스트로 확인한다. */
@Tag(name = "Comment", description = "방송 댓글")
public interface ApiV1CommentSpec {

    String PROBLEM_DETAIL_REF = "#/components/schemas/ProblemDetail";
    String PROBLEM_JSON = "application/problem+json";

    // 두 요구사항은 애너테이션만으로는 "또는"으로 나가므로 CommentOpenApiConfig가 "쿠키 그리고 CSRF" 하나로 합친다
    @Operation(summary = "댓글 작성",
            description = "로그인한 활성 회원이 방송에 댓글을 쓴다. 방송 상태(READY·LIVE·INTERRUPTED·ENDED)와 관계없이 쓸 수 있다. "
                    + "작성자는 인증 정보로 정하고 요청 본문에 받지 않는다. 응답은 저장된 값이며 Location 헤더는 없다.",
            security = {@SecurityRequirement(name = OpenApiConfig.ACCESS_TOKEN_COOKIE_SCHEME),
                    @SecurityRequirement(name = OpenApiConfig.CSRF_HEADER_SCHEME)})
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "저장된 댓글",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = CommentResponse.class))),
            @ApiResponse(responseCode = "400", description = "본문 규칙 위반(code=COMMON_INVALID_INPUT, errors[] field=content) 또는 "
                    + "본문 없음·JSON 오류·방송 ID 범위 초과(code=COMMON_BAD_REQUEST)",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "401", description = "인증 없음·세션 만료 또는 회원을 찾을 수 없음. code=AUTH_UNAUTHENTICATED",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "403", description = "활성 회원이 아님(AUTH_ACCESS_DENIED) 또는 CSRF 실패(AUTH_CSRF_INVALID)",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "404", description = "없는 방송 또는 삭제된 방송. code=BROADCAST_NOT_FOUND",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "500", description = "회원 조회·저장 장애 등 서버 오류. 저장되지 않는다. code=COMMON_INTERNAL_ERROR",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "503", description = "로그인 세션 저장소 장애. code=AUTH_SESSION_STORE_UNAVAILABLE",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    })
    ResponseEntity<CommentResponse> create(@Parameter(description = "방송 ID") long broadcastId,
                                           @Parameter(hidden = true) AuthenticatedMember me, CommentCreateRequest request);

    @Operation(summary = "댓글 목록",
            description = "방송의 댓글을 최신순(작성 시각 내림차순, 같으면 ID 내림차순)으로 조회한다. 로그인하지 않아도 되고 방송 상태와 관계없다. "
                    + "삭제된 댓글은 목록과 전체 수에서 빠진다. 마지막 페이지를 넘으면 빈 목록이다. 페이지를 넘기는 사이 댓글이 작성·삭제되면 "
                    + "중복·누락이 생기거나 전체 수가 잠시 맞지 않을 수 있다.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "댓글 한 페이지",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = CommentPageResponse.class))),
            @ApiResponse(responseCode = "400", description = "page·size 범위 위반 또는 page×size 초과(code=COMMON_INVALID_INPUT), "
                    + "숫자가 아니거나 범위를 넘는 page·size, 범위를 넘는 방송 ID(code=COMMON_BAD_REQUEST)",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "404", description = "없는 방송 또는 삭제된 방송. code=BROADCAST_NOT_FOUND",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "500", description = "작성자를 회원에서 찾지 못함, 회원 조회 장애 등 서버 오류. code=COMMON_INTERNAL_ERROR",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    })
    CommentPageResponse list(@Parameter(description = "방송 ID") long broadcastId,
                             @Parameter(description = "페이지 번호(0부터, 기본 0)") Integer page,
                             @Parameter(description = "페이지 크기(1~100, 기본 20)") Integer size);
}
