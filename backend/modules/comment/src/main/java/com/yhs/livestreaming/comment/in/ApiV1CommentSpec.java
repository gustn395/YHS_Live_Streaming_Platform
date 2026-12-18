package com.yhs.livestreaming.comment.in;

import com.yhs.livestreaming.comment.in.dto.CommentCreateRequest;
import com.yhs.livestreaming.comment.in.dto.CommentPageResponse;
import com.yhs.livestreaming.comment.in.dto.CommentResponse;
import com.yhs.livestreaming.comment.in.dto.CommentUpdateRequest;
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
                    + "작성자는 인증 정보로 정하고 요청 본문에 받지 않는다. expectedMemberId는 화면이 보여 준 회원과 로그인한 회원이 같은지 "
                    + "비교하는 데만 쓴다. 응답은 저장된 값이며 Location 헤더는 없다.",
            security = {@SecurityRequirement(name = OpenApiConfig.ACCESS_TOKEN_COOKIE_SCHEME),
                    @SecurityRequirement(name = OpenApiConfig.CSRF_HEADER_SCHEME)})
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "저장된 댓글",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = CommentResponse.class))),
            @ApiResponse(responseCode = "400", description = "expectedMemberId 없음·0 이하(code=COMMON_INVALID_INPUT, errors[] "
                    + "field=expectedMemberId), 본문 규칙 위반(code=COMMON_INVALID_INPUT, errors[] field=content) 또는 본문 없음·JSON "
                    + "오류·정수가 아닌 expectedMemberId·방송 ID 범위 초과(code=COMMON_BAD_REQUEST)",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "401", description = "인증 없음·세션 만료 또는 회원을 찾을 수 없음. code=AUTH_UNAUTHENTICATED",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "403", description = "활성 회원이 아님(AUTH_ACCESS_DENIED) 또는 CSRF 실패(AUTH_CSRF_INVALID)",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "404", description = "없는 방송 또는 삭제된 방송. code=BROADCAST_NOT_FOUND",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "409", description = "expectedMemberId가 로그인한 회원과 다름. 저장되지 않고 쿠키도 바뀌지 않는다. "
                    + "code=MEMBER_EXPECTED_MEMBER_MISMATCH",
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

    @Operation(summary = "댓글 수정",
            description = "작성자가 본문을 바꾼다. 삭제되지 않은 방송이면 방송 상태와 관계없다. 정규화한 본문이 같으면 아무것도 바꾸지 않고 "
                    + "성공한다. 요청에 버전을 받지 않으므로 오래된 화면에서 나중에 저장하면 앞선 수정을 덮어쓸 수 있다. 응답은 저장된 값이다.",
            security = {@SecurityRequirement(name = OpenApiConfig.ACCESS_TOKEN_COOKIE_SCHEME),
                    @SecurityRequirement(name = OpenApiConfig.CSRF_HEADER_SCHEME)})
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "저장된 댓글",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = CommentResponse.class))),
            @ApiResponse(responseCode = "400", description = "본문 규칙 위반(code=COMMON_INVALID_INPUT, errors[] field=content) 또는 "
                    + "본문 없음·JSON 오류·방송 ID나 댓글 ID 범위 초과(code=COMMON_BAD_REQUEST)",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "401", description = "인증 없음·세션 만료 또는 회원을 찾을 수 없음. code=AUTH_UNAUTHENTICATED",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "403", description = "활성 회원이 아니거나 작성자가 아님(AUTH_ACCESS_DENIED) "
                    + "또는 CSRF 실패(AUTH_CSRF_INVALID)",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "404", description = "없거나 삭제된 방송(BROADCAST_NOT_FOUND), 없거나 삭제된 댓글 "
                    + "또는 다른 방송의 댓글(COMMENT_NOT_FOUND)",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "409", description = "다른 변경과 겹쳐 반영되지 않음. 최신 상태를 확인한 뒤 다시 요청한다. "
                    + "code=COMMENT_CHANGE_CONFLICT",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "500", description = "회원 조회·저장 장애 등 서버 오류. 변경되지 않는다. code=COMMON_INTERNAL_ERROR",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "503", description = "로그인 세션 저장소 장애. code=AUTH_SESSION_STORE_UNAVAILABLE",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    })
    CommentResponse edit(@Parameter(description = "방송 ID") long broadcastId,
                         @Parameter(description = "댓글 ID") long commentId,
                         @Parameter(hidden = true) AuthenticatedMember me, CommentUpdateRequest request);

    @Operation(summary = "댓글 삭제",
            description = "작성자가 댓글을 논리 삭제한다. 삭제되지 않은 방송이면 방송 상태와 관계없다. 작성자가 이미 삭제한 댓글을 다시 삭제하면 "
                    + "아무것도 바꾸지 않고 성공한다. 방송 소유자는 다른 회원의 댓글을 삭제할 수 없다.",
            security = {@SecurityRequirement(name = OpenApiConfig.ACCESS_TOKEN_COOKIE_SCHEME),
                    @SecurityRequirement(name = OpenApiConfig.CSRF_HEADER_SCHEME)})
    @ApiResponses({
            @ApiResponse(responseCode = "204", description = "삭제됨(이미 삭제된 댓글 포함)", content = @Content),
            @ApiResponse(responseCode = "400", description = "방송 ID나 댓글 ID 범위 초과. code=COMMON_BAD_REQUEST",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "401", description = "인증 없음·세션 만료 또는 회원을 찾을 수 없음. code=AUTH_UNAUTHENTICATED",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "403", description = "활성 회원이 아니거나 작성자가 아님(AUTH_ACCESS_DENIED) "
                    + "또는 CSRF 실패(AUTH_CSRF_INVALID)",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "404", description = "없거나 삭제된 방송(BROADCAST_NOT_FOUND), 없는 댓글 "
                    + "또는 다른 방송의 댓글(COMMENT_NOT_FOUND)",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "409", description = "다른 변경과 겹쳐 반영되지 않음. 최신 상태를 확인한 뒤 다시 요청한다. "
                    + "code=COMMENT_CHANGE_CONFLICT",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "500", description = "회원 조회·저장 장애 등 서버 오류. 변경되지 않는다. code=COMMON_INTERNAL_ERROR",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "503", description = "로그인 세션 저장소 장애. code=AUTH_SESSION_STORE_UNAVAILABLE",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    })
    ResponseEntity<Void> delete(@Parameter(description = "방송 ID") long broadcastId,
                                @Parameter(description = "댓글 ID") long commentId,
                                @Parameter(hidden = true) AuthenticatedMember me);
}
