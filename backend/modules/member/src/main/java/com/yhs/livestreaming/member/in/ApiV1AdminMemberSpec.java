package com.yhs.livestreaming.member.in;

import com.yhs.livestreaming.global.auth.AuthenticatedMember;
import com.yhs.livestreaming.global.openapi.OpenApiConfig;
import com.yhs.livestreaming.member.domain.AccountStatus;
import com.yhs.livestreaming.member.domain.AccountType;
import com.yhs.livestreaming.member.domain.MemberRole;
import com.yhs.livestreaming.member.in.dto.AdminMemberPageResponse;
import com.yhs.livestreaming.member.in.dto.AdminMemberResponse;
import com.yhs.livestreaming.member.in.dto.AdminRoleChangeRequest;
import com.yhs.livestreaming.member.in.dto.AdminStatusChangeRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestBody;

/**
 * 관리자 회원 API의 Swagger Spec(MB-D036, G-D017, G-D008). 모든 요청에 ADMIN 역할의 Access 쿠키가 필요하고, 변경 요청은
 * CSRF 헤더({@code X-XSRF-TOKEN}, G-D014)도 필요하다. 변경 요청의 두 요구사항은 {@link MemberOpenApiConfig}가 "쿠키 그리고
 * CSRF" 하나로 합친다. 응답은 {@code Cache-Control: no-store}다.
 */
@Tag(name = "Admin Member", description = "관리자의 회원 조회·정지·역할 변경(ADMIN 전용)")
public interface ApiV1AdminMemberSpec {

    String PROBLEM_DETAIL_REF = "#/components/schemas/ProblemDetail";
    String PROBLEM_JSON = "application/problem+json";
    String ACCESS_SCHEME = OpenApiConfig.ACCESS_TOKEN_COOKIE_SCHEME;
    String CSRF_SCHEME = OpenApiConfig.CSRF_HEADER_SCHEME;

    @Operation(summary = "회원 목록·검색",
            description = "회원을 memberId 내림차순으로 페이지 단위로 돌려준다. 조건은 모두 AND다. status·role·accountType은 정확히 "
                    + "일치, username·email은 앞뒤 공백 제거·소문자 뒤 접두 일치(2자 이상, username 최대 20자, email 최대 "
                    + "255자, %·_는 글자 그대로). 빈 검색어는 조건이 아니다.",
            security = @SecurityRequirement(name = ACCESS_SCHEME))
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "회원 목록 한 페이지"),
            @ApiResponse(responseCode = "400", description = "page·size·검색어·필터 값 오류. code=COMMON_INVALID_INPUT",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "401", description = "인증 없음·세션 만료. code=AUTH_UNAUTHENTICATED",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "403", description = "ADMIN 아님. code=AUTH_ACCESS_DENIED",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "503", description = "인증 저장소 장애. code=AUTH_SESSION_STORE_UNAVAILABLE",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    })
    ResponseEntity<AdminMemberPageResponse> search(
            @Parameter(description = "페이지 번호(0부터, 기본 0)") Integer page,
            @Parameter(description = "페이지 크기(1~100, 기본 20)") Integer size,
            @Parameter(description = "계정 상태") AccountStatus status,
            @Parameter(description = "회원 역할") MemberRole role,
            @Parameter(description = "계정 유형") AccountType accountType,
            @Parameter(description = "username 접두어") String username,
            @Parameter(description = "이메일 접두어") String email);

    @Operation(summary = "회원 단건 조회", security = @SecurityRequirement(name = ACCESS_SCHEME))
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "회원 정보"),
            @ApiResponse(responseCode = "401", description = "인증 없음·세션 만료. code=AUTH_UNAUTHENTICATED",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "403", description = "ADMIN 아님. code=AUTH_ACCESS_DENIED",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "404", description = "회원 없음. code=MEMBER_NOT_FOUND",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "503", description = "인증 저장소 장애. code=AUTH_SESSION_STORE_UNAVAILABLE",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    })
    ResponseEntity<AdminMemberResponse> get(@Parameter(description = "회원 ID") long memberId);

    @Operation(summary = "회원 정지·해제",
            description = "ACTIVE 회원을 정지(DISABLED)하거나 DISABLED 회원을 해제(ACTIVE)하고 변경 후 정보를 돌려준다. 정지는 그 "
                    + "회원의 모든 로그인 세션·진행 중 OTP·재설정 링크를 무효로 하고, 해제는 남아 있는 OTP·재설정 링크를 지운다"
                    + "(정지 전 로그인은 되살아나지 않는다). 사유와 함께 감사 이력에 남는다.",
            security = {@SecurityRequirement(name = ACCESS_SCHEME), @SecurityRequirement(name = CSRF_SCHEME)})
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "변경 후 회원 정보"),
            @ApiResponse(responseCode = "400", description = "status·reason 오류. code=COMMON_INVALID_INPUT",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "401", description = "인증 없음·세션 만료. code=AUTH_UNAUTHENTICATED",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "403",
                    description = "CSRF 실패(code=AUTH_CSRF_INVALID) 또는 ADMIN 아님(code=AUTH_ACCESS_DENIED)",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "404", description = "회원 없음. code=MEMBER_NOT_FOUND",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "409", description = "PENDING 대상·같은 값(code=MEMBER_ADMIN_TRANSITION_NOT_ALLOWED), "
                    + "자기 자신 정지(code=MEMBER_ADMIN_SELF_CHANGE_FORBIDDEN), 마지막 관리자 정지"
                    + "(code=MEMBER_LAST_ADMIN_PROTECTED), 다른 관리자 변경과 겹침(code=MEMBER_ADMIN_CHANGE_CONFLICT)",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "500", description = "처리 결과 확인 불가. code=COMMON_INTERNAL_ERROR",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "503", description = "인증 저장소 장애(변경 없음). code=AUTH_SESSION_STORE_UNAVAILABLE",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    })
    ResponseEntity<AdminMemberResponse> changeStatus(@Parameter(hidden = true) AuthenticatedMember me,
                                                     @Parameter(description = "회원 ID") long memberId,
                                                     @RequestBody AdminStatusChangeRequest request);

    @Operation(summary = "회원 역할 변경",
            description = "ACTIVE·DISABLED 회원의 역할을 바꾸고 변경 후 정보를 돌려준다. 그 회원의 모든 로그인 세션을 폐기하므로 "
                    + "다시 로그인하면 새 역할이 적용된다. 사유와 함께 감사 이력에 남는다.",
            security = {@SecurityRequirement(name = ACCESS_SCHEME), @SecurityRequirement(name = CSRF_SCHEME)})
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "변경 후 회원 정보"),
            @ApiResponse(responseCode = "400", description = "role·reason 오류. code=COMMON_INVALID_INPUT",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "401", description = "인증 없음·세션 만료. code=AUTH_UNAUTHENTICATED",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "403",
                    description = "CSRF 실패(code=AUTH_CSRF_INVALID) 또는 ADMIN 아님(code=AUTH_ACCESS_DENIED)",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "404", description = "회원 없음. code=MEMBER_NOT_FOUND",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "409", description = "PENDING 대상·같은 값(code=MEMBER_ADMIN_TRANSITION_NOT_ALLOWED), "
                    + "자기 자신 강등(code=MEMBER_ADMIN_SELF_CHANGE_FORBIDDEN), 마지막 관리자 강등"
                    + "(code=MEMBER_LAST_ADMIN_PROTECTED), 다른 관리자 변경과 겹침(code=MEMBER_ADMIN_CHANGE_CONFLICT)",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "500", description = "처리 결과 확인 불가. code=COMMON_INTERNAL_ERROR",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "503", description = "인증 저장소 장애(변경 없음). code=AUTH_SESSION_STORE_UNAVAILABLE",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    })
    ResponseEntity<AdminMemberResponse> changeRole(@Parameter(hidden = true) AuthenticatedMember me,
                                                   @Parameter(description = "회원 ID") long memberId,
                                                   @RequestBody AdminRoleChangeRequest request);
}
