package com.yhs.livestreaming.member.in;

import com.yhs.livestreaming.global.auth.AuthenticatedMember;
import com.yhs.livestreaming.global.openapi.OpenApiConfig;
import com.yhs.livestreaming.member.in.dto.ExpectedMemberRequest;
import com.yhs.livestreaming.member.in.dto.MemberProfileResponse;
import com.yhs.livestreaming.member.in.dto.NicknameUpdateRequest;
import com.yhs.livestreaming.member.in.dto.PasswordChangeRequest;
import com.yhs.livestreaming.member.in.dto.WithdrawalOtpResponse;
import com.yhs.livestreaming.member.in.dto.WithdrawalRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestBody;

/**
 * 회원 정보 API의 Swagger Spec(MB-D028, G-D008). 컨트롤러는 이 인터페이스를 구현하고, 문서와 실제 응답이 같은지는 통합 테스트로
 * 확인한다. 모든 요청에 Access 쿠키가 필요하고, 수정 요청은 CSRF 헤더({@code X-XSRF-TOKEN}, G-D014)도 필요하다.
 */
@Tag(name = "Member", description = "로그인한 회원 본인의 정보")
public interface ApiV1MemberSpec {

    String PROBLEM_DETAIL_REF = "#/components/schemas/ProblemDetail";
    String PROBLEM_JSON = "application/problem+json";
    String ACCESS_SCHEME = OpenApiConfig.ACCESS_TOKEN_COOKIE_SCHEME;
    String CSRF_SCHEME = OpenApiConfig.CSRF_HEADER_SCHEME;
    /** 예상 memberId 일치 검증(MB-D048). */
    String EXPECTED_MEMBER_NOTE_DESC = "요청 본문 expectedMemberId(필수)에 화면이 확인한 회원 ID를 보낸다. 로그인한 회원과 다르면 "
            + "아무것도 바꾸지 않고 409이며 쿠키·CSRF 토큰은 그대로다.";
    String BAD_EXPECTED_MEMBER_DESC = "expectedMemberId 누락·범위 밖(code=COMMON_INVALID_INPUT) 또는 본문 없음·JSON·타입 오류"
            + "(code=COMMON_BAD_REQUEST)";
    String EXPECTED_MEMBER_MISMATCH_DESC = "확인한 회원과 로그인한 회원이 다름(아무것도 바뀌지 않음, 쿠키·CSRF 토큰 유지). "
            + "code=MEMBER_EXPECTED_MEMBER_MISMATCH";

    @Operation(summary = "내 정보 조회",
            description = "로그인한 회원 본인의 정보를 돌려준다. 요청마다 계정 상태를 다시 확인한다: 사용이 중지된 계정이면 이 로그인 "
                    + "세션을 폐기하고 인증 쿠키를 지운 뒤 403, 회원이 없으면 세션을 폐기하고 인증 쿠키를 지운 뒤 401이다.",
            security = @SecurityRequirement(name = ACCESS_SCHEME))
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "내 정보"),
            @ApiResponse(responseCode = "401", description = "인증 없음·세션 만료·회원 없음. code=AUTH_UNAUTHENTICATED",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "403", description = "사용이 중지된 계정. code=MEMBER_ACCOUNT_DISABLED",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "503", description = "인증 저장소 장애. code=AUTH_SESSION_STORE_UNAVAILABLE",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    })
    ResponseEntity<MemberProfileResponse> getMyProfile(@Parameter(hidden = true) AuthenticatedMember me,
                                                       @Parameter(hidden = true) HttpServletResponse httpResponse);

    // 아래 두 요구사항은 애너테이션만으로는 "또는"으로 나가므로, MemberOpenApiConfig가 "쿠키 그리고 CSRF" 하나로 합친다
    @Operation(summary = "닉네임 수정",
            description = "로그인한 회원 본인의 닉네임을 바꾸고 바뀐 내 정보를 돌려준다. 닉네임만 바꿀 수 있다(2~20자, 중복 허용). "
                    + "계정 상태 처리는 내 정보 조회와 같다.",
            security = {@SecurityRequirement(name = ACCESS_SCHEME), @SecurityRequirement(name = CSRF_SCHEME)})
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "수정한 내 정보"),
            @ApiResponse(responseCode = "400", description = "닉네임·expectedMemberId 형식 오류(필드 없음 포함, "
                    + "code=COMMON_INVALID_INPUT, errors[]) 또는 JSON 오류·expectedMemberId가 정수 리터럴이 아님(code=COMMON_BAD_REQUEST)",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "401", description = "인증 없음·세션 만료·회원 없음. code=AUTH_UNAUTHENTICATED",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "403",
                    description = "CSRF 실패(code=AUTH_CSRF_INVALID) 또는 사용이 중지된 계정(code=MEMBER_ACCOUNT_DISABLED)",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "409",
                    description = "화면이 확인한 회원과 로그인한 회원이 다름. code=MEMBER_EXPECTED_MEMBER_MISMATCH(MB-D055). 변경하지 않고 쿠키 유지",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "503", description = "인증 저장소 장애. code=AUTH_SESSION_STORE_UNAVAILABLE",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    })
    ResponseEntity<MemberProfileResponse> changeNickname(@Parameter(hidden = true) AuthenticatedMember me,
                                                         @RequestBody NicknameUpdateRequest request,
                                                         @Parameter(hidden = true) HttpServletResponse httpResponse);

    @Operation(summary = "비밀번호 변경",
            description = "LOCAL 회원이 현재 비밀번호를 확인받고 비밀번호를 바꾼다. 성공하면 이 브라우저의 로그인은 유지되고(쿠키·CSRF "
                    + "토큰 그대로) 같은 회원의 다른 로그인 세션은 모두 폐기된다. 현재 비밀번호를 10번 연속 틀리면 15분 동안 바꿀 수 "
                    + "없다. 계정 상태 처리는 내 정보 조회와 같다.",
            security = {@SecurityRequirement(name = ACCESS_SCHEME), @SecurityRequirement(name = CSRF_SCHEME)})
    @ApiResponses({
            @ApiResponse(responseCode = "204", description = "변경됨"),
            @ApiResponse(responseCode = "400", description = "현재 비밀번호 불일치(code=MEMBER_CURRENT_PASSWORD_MISMATCH), "
                    + "새 비밀번호 정책 위반(code=COMMON_INVALID_INPUT, errors[] field=newPassword), 유출 비밀번호"
                    + "(code=MEMBER_PASSWORD_BREACHED), 비밀번호가 없는 계정(code=MEMBER_PASSWORD_CHANGE_NOT_ALLOWED)",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "401", description = "인증 없음·세션 만료·회원 없음. code=AUTH_UNAUTHENTICATED",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "403",
                    description = "CSRF 실패(code=AUTH_CSRF_INVALID) 또는 사용이 중지된 계정(code=MEMBER_ACCOUNT_DISABLED)",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "409", description = "동시에 다른 변경이 먼저 반영됨. code=MEMBER_PASSWORD_CHANGE_CONFLICT",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "429", description = "현재 비밀번호 실패가 많음(Retry-After). "
                    + "code=MEMBER_PASSWORD_CHANGE_TEMPORARILY_BLOCKED",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "503", description = "인증 저장소 장애(code=AUTH_SESSION_STORE_UNAVAILABLE) 또는 "
                    + "유출 비밀번호 확인 불가(code=MEMBER_PASSWORD_CHECK_UNAVAILABLE)",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    })
    ResponseEntity<Void> changePassword(@Parameter(hidden = true) AuthenticatedMember me,
                                        @RequestBody PasswordChangeRequest request,
                                        @Parameter(hidden = true) HttpServletResponse httpResponse);

    @Operation(summary = "모든 기기 로그아웃",
            description = "이 브라우저를 포함해 로그인한 모든 기기의 로그인 세션을 폐기하고, 진행 중인 로그인 OTP를 무효로 한다. "
                    + "비밀번호 재설정 링크는 그대로다. 성공하면 Access·Refresh·OTP Challenge 쿠키를 지우고 CSRF 토큰을 새로 "
                    + "만든다. 이미 OTP 확인을 마치고 완료 중인 로그인까지 취소하지는 않는다. " + EXPECTED_MEMBER_NOTE_DESC,
            security = {@SecurityRequirement(name = ACCESS_SCHEME), @SecurityRequirement(name = CSRF_SCHEME)})
    @ApiResponses({
            @ApiResponse(responseCode = "204", description = "모든 기기에서 로그아웃됨(쿠키 삭제, 새 XSRF-TOKEN)"),
            @ApiResponse(responseCode = "400", description = BAD_EXPECTED_MEMBER_DESC,
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "401", description = "인증 없음·세션 만료. code=AUTH_UNAUTHENTICATED",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "403", description = "CSRF 실패. code=AUTH_CSRF_INVALID",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "409", description = EXPECTED_MEMBER_MISMATCH_DESC,
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "503", description = "인증 저장소 장애(쿠키·CSRF 토큰 유지, 다시 시도 가능). "
                    + "code=AUTH_SESSION_STORE_UNAVAILABLE",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    })
    ResponseEntity<Void> logoutAll(@Parameter(hidden = true) AuthenticatedMember me,
                                   @RequestBody ExpectedMemberRequest request,
                                   @Parameter(hidden = true) HttpServletRequest httpRequest,
                                   @Parameter(hidden = true) HttpServletResponse httpResponse);

    @Operation(summary = "탈퇴 인증 번호 받기",
            description = "Google로 가입한 회원이 탈퇴 본인 확인용 4자리 인증 번호를 현재 이메일로 받는다. 인증 번호는 5분 동안, "
                    + "이 로그인 세션에서만 쓸 수 있고 새로 받으면 이전 번호는 무효다. 발급 간격(60초)·횟수 제한은 로그인 인증 번호와 "
                    + "함께 센다. 비밀번호로 가입한 회원은 쓸 수 없다(비밀번호로 탈퇴). 계정 상태 처리는 내 정보 조회와 같다. "
                    + EXPECTED_MEMBER_NOTE_DESC,
            security = {@SecurityRequirement(name = ACCESS_SCHEME), @SecurityRequirement(name = CSRF_SCHEME)})
    @ApiResponses({
            @ApiResponse(responseCode = "202", description = "인증 번호 발송됨(만료 시각)"),
            @ApiResponse(responseCode = "400", description = "비밀번호로 가입한 회원(code=MEMBER_WITHDRAWAL_METHOD_MISMATCH) "
                    + "또는 " + BAD_EXPECTED_MEMBER_DESC,
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "401", description = "인증 없음·세션 만료·회원 없음. code=AUTH_UNAUTHENTICATED",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "403",
                    description = "CSRF 실패(code=AUTH_CSRF_INVALID) 또는 사용이 중지된 계정(code=MEMBER_ACCOUNT_DISABLED)",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "409", description = EXPECTED_MEMBER_MISMATCH_DESC,
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "429", description = "인증 번호 발급 간격·횟수 또는 확인 실패 한도 초과(Retry-After). "
                    + "code=AUTH_OTP_RATE_LIMITED",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "503", description = "메일 발송 실패(code=MEMBER_OTP_DELIVERY_UNAVAILABLE) 또는 인증 "
                    + "저장소 장애(code=AUTH_SESSION_STORE_UNAVAILABLE)",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    })
    ResponseEntity<WithdrawalOtpResponse> issueWithdrawalOtp(@Parameter(hidden = true) AuthenticatedMember me,
                                                             @RequestBody ExpectedMemberRequest request,
                                                             @Parameter(hidden = true) HttpServletResponse httpResponse);

    @Operation(summary = "회원 탈퇴",
            description = "본인 확인 뒤 탈퇴한다. 비밀번호로 가입한 회원은 password(현재 비밀번호, 10번 연속 틀리면 비밀번호 변경과 "
                    + "함께 15분 차단), Google로 가입한 회원은 otp(탈퇴 인증 번호)를 하나만 보낸다. 탈퇴하면 개인정보가 즉시 "
                    + "익명화되고 모든 기기의 로그인·진행 중인 인증이 폐기되며, 같은 이메일로 새로 가입할 수 있다(다른 회원). "
                    + "성공하면 Access·Refresh·OTP Challenge 쿠키를 지우고 CSRF 토큰을 새로 만든다. 마지막 관리자는 탈퇴할 수 "
                    + "없다. " + EXPECTED_MEMBER_NOTE_DESC,
            security = {@SecurityRequirement(name = ACCESS_SCHEME), @SecurityRequirement(name = CSRF_SCHEME)})
    @ApiResponses({
            @ApiResponse(responseCode = "204", description = "탈퇴됨(쿠키 삭제, 새 XSRF-TOKEN)"),
            @ApiResponse(responseCode = "400", description = BAD_EXPECTED_MEMBER_DESC + ", "
                    + "입력 오류(둘 다·둘 다 없음·형식, code=COMMON_INVALID_INPUT), "
                    + "현재 비밀번호 불일치(code=MEMBER_CURRENT_PASSWORD_MISMATCH), 계정 유형과 다른 확인 방식"
                    + "(code=MEMBER_WITHDRAWAL_METHOD_MISMATCH), 인증 번호 불일치(code=MEMBER_WITHDRAWAL_OTP_MISMATCH), "
                    + "인증 번호 없음·만료·횟수 소진·다른 세션(code=MEMBER_WITHDRAWAL_OTP_INVALID)",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "401", description = "인증 없음·세션 만료·회원 없음. code=AUTH_UNAUTHENTICATED",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "403",
                    description = "CSRF 실패(code=AUTH_CSRF_INVALID) 또는 사용이 중지된 계정(code=MEMBER_ACCOUNT_DISABLED)",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "409", description = EXPECTED_MEMBER_MISMATCH_DESC + ", 마지막 관리자"
                    + "(code=MEMBER_LAST_ADMIN_PROTECTED), 다른 변경과 겹침(code=MEMBER_ADMIN_CHANGE_CONFLICT), 확인한 "
                    + "비밀번호가 그 사이 바뀜(code=MEMBER_PASSWORD_CHANGE_CONFLICT)",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "429", description = "비밀번호 실패가 많음(code="
                    + "MEMBER_PASSWORD_CHANGE_TEMPORARILY_BLOCKED) 또는 인증 번호 확인 실패 한도(code=AUTH_OTP_RATE_LIMITED). "
                    + "Retry-After",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "503", description = "인증 저장소 장애(탈퇴되지 않음, 쿠키·CSRF 토큰 유지). "
                    + "code=AUTH_SESSION_STORE_UNAVAILABLE",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    })
    ResponseEntity<Void> withdraw(@Parameter(hidden = true) AuthenticatedMember me,
                                  @RequestBody WithdrawalRequest request,
                                  @Parameter(hidden = true) HttpServletRequest httpRequest,
                                  @Parameter(hidden = true) HttpServletResponse httpResponse);
}
