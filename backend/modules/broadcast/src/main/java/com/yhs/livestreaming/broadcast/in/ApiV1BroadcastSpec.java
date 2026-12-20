package com.yhs.livestreaming.broadcast.in;

import com.yhs.livestreaming.broadcast.in.dto.BroadcastCreateRequest;
import com.yhs.livestreaming.broadcast.in.dto.BroadcastResponse;
import com.yhs.livestreaming.broadcast.in.dto.BroadcastUpdateRequest;
import com.yhs.livestreaming.broadcast.in.dto.MyBroadcastPageResponse;
import com.yhs.livestreaming.broadcast.in.dto.PublicBroadcastPageResponse;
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
import org.springframework.web.bind.annotation.RequestBody;

/**
 * 방송 API의 Swagger Spec(원문 4.5, G-D008). 컨트롤러가 이 인터페이스를 구현하고, 문서와 실제 응답이 같은지는 통합 테스트로 확인한다.
 * 생성·수정·삭제는 Access 쿠키와 CSRF 헤더({@code X-XSRF-TOKEN}, G-D014)가 모두 필요하고, 상세·공개 목록은 공개, 내 방송은 Access 쿠키가 필요하다.
 */
@Tag(name = "Broadcast", description = "방송 생성·조회·수정·삭제")
public interface ApiV1BroadcastSpec {

    String PROBLEM_DETAIL_REF = "#/components/schemas/ProblemDetail";
    String PROBLEM_JSON = "application/problem+json";
    String ACCESS_SCHEME = OpenApiConfig.ACCESS_TOKEN_COOKIE_SCHEME;
    String CSRF_SCHEME = OpenApiConfig.CSRF_HEADER_SCHEME;
    String PAGE_PARAM_DESC = "페이지 번호(0 이상, 기본 0). page×size가 2147483647을 넘으면 400";
    String SIZE_PARAM_DESC = "페이지 크기(1~100, 기본 20)";
    String OWNER_MISSING_DESC ="방송 소유자 회원을 찾을 수 없음(데이터 손상, BC-D027). code=COMMON_INTERNAL_ERROR";

    // 두 요구사항은 애너테이션만으로는 "또는"으로 나가므로 BroadcastOpenApiConfig가 "쿠키 그리고 CSRF" 하나로 합친다
    @Operation(summary = "방송 생성",
            description = "로그인한 회원의 READY 방송을 만든다. 소유자는 인증 정보로 정하고 요청 본문에 받지 않는다. 제목·설명은 앞뒤 "
                    + "공백을 제거한 뒤 검사·저장한다(제목 1~150자, 설명 최대 500자, 글자 수는 유니코드 문자 기준). 소유자 회원을 "
                    + "찾지 못하면 아무것도 저장하지 않는다. 저장 전에 회원 상태를 확인하며, 활성 회원이 아니면(가입 대기·정지·탈퇴) "
                    + "403이다. 회원 상태 변경(탈퇴·정지)과 겹쳐 확인이 제한 시간 안에 끝나지 않으면 409이며 자동 재시도하지 않는다.",
            security = {@SecurityRequirement(name = ACCESS_SCHEME), @SecurityRequirement(name = CSRF_SCHEME)})
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "만든 방송 상세",
                    headers = @Header(name = "Location", description = "만든 방송의 상세 경로(/api/v1/broadcasts/{id})",
                            schema = @Schema(type = "string")),
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = BroadcastResponse.class))),
            @ApiResponse(responseCode = "400", description = "제목·설명·expectedMemberId 형식 오류(필드 없음 포함, "
                    + "code=COMMON_INVALID_INPUT, errors[]) 또는 본문 없음·JSON 오류·expectedMemberId가 정수 리터럴이 아님"
                    + "(code=COMMON_BAD_REQUEST)",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "401", description = "인증 없음·세션 만료. code=AUTH_UNAUTHENTICATED",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "403", description = "활성 회원이 아님(AUTH_ACCESS_DENIED) 또는 CSRF 실패(AUTH_CSRF_INVALID)",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "409", description = "회원 상태 변경과 경쟁해 확인 제한 시간 초과(code=BROADCAST_CHANGE_CONFLICT) "
                    + "또는 화면이 확인한 회원과 로그인한 회원이 다름(code=MEMBER_EXPECTED_MEMBER_MISMATCH, BC-D077). 저장하지 않는다",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "500", description = OWNER_MISSING_DESC,
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    })
    ResponseEntity<BroadcastResponse> create(@Parameter(hidden = true) AuthenticatedMember me,
                                             @RequestBody BroadcastCreateRequest request);

    @Operation(summary = "방송 수정",
            description = "본인의 삭제되지 않은 방송은 모든 상태에서 제목·설명을 수정할 수 있다. 제목은 필수이고 설명 생략·null·공백은 "
                    + "기존 설명 삭제다. 정규화 후 값이 같으면 204이며 수정 시각·버전을 유지한다. 경쟁 충돌은 409이며 자동 재시도하지 않는다.",
            security = {@SecurityRequirement(name = ACCESS_SCHEME), @SecurityRequirement(name = CSRF_SCHEME)})
    @ApiResponses({
            @ApiResponse(responseCode = "204", description = "수정 성공 또는 동일 값", content = @Content),
            @ApiResponse(responseCode = "400", description = "제목·설명 형식 오류(COMMON_INVALID_INPUT) 또는 본문·JSON 오류(COMMON_BAD_REQUEST)",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "401", description = "인증 없음·세션 만료. code=AUTH_UNAUTHENTICATED",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "403", description = "타인 방송(AUTH_ACCESS_DENIED) 또는 CSRF 실패(AUTH_CSRF_INVALID)",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "404", description = "없는 방송 또는 삭제된 방송. code=BROADCAST_NOT_FOUND",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "409", description = "수정·삭제 경쟁 충돌. code=BROADCAST_CHANGE_CONFLICT",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    })
    ResponseEntity<Void> update(@Parameter(description = "방송 ID") long id,
                                @Parameter(hidden = true) AuthenticatedMember me,
                                @RequestBody BroadcastUpdateRequest request);

    @Operation(summary = "방송 삭제",
            description = "본인의 READY·ENDED 방송을 논리 삭제한다. LIVE·INTERRUPTED는 409다. 없는 방송과 이미 삭제된 방송은 404, "
                    + "존재하는 타인 방송은 상태와 관계없이 403이다. 경쟁 충돌은 409이며 자동 재시도하지 않는다.",
            security = {@SecurityRequirement(name = ACCESS_SCHEME), @SecurityRequirement(name = CSRF_SCHEME)})
    @ApiResponses({
            @ApiResponse(responseCode = "204", description = "삭제 성공", content = @Content),
            @ApiResponse(responseCode = "401", description = "인증 없음·세션 만료. code=AUTH_UNAUTHENTICATED",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "403", description = "타인 방송(AUTH_ACCESS_DENIED) 또는 CSRF 실패(AUTH_CSRF_INVALID)",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "404", description = "없는 방송 또는 삭제된 방송. code=BROADCAST_NOT_FOUND",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "409", description = "삭제 불가 상태(BROADCAST_DELETE_NOT_ALLOWED) 또는 경쟁 충돌(BROADCAST_CHANGE_CONFLICT)",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    })
    ResponseEntity<Void> delete(@Parameter(description = "방송 ID") long id,
                                @Parameter(hidden = true) AuthenticatedMember me);

    @Operation(summary = "방송 상세",
            description = "누구나 조회할 수 있다. 상태와 서버 기준 재연결 마감 시각을 돌려준다. 없는 방송과 삭제된 방송은 모두 404다.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "방송 상세"),
            @ApiResponse(responseCode = "404", description = "없는 방송 또는 삭제된 방송. code=BROADCAST_NOT_FOUND",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "500", description = OWNER_MISSING_DESC,
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    })
    ResponseEntity<BroadcastResponse> getDetail(@Parameter(description = "방송 ID", example = "10") long id);

    @Operation(summary = "내 방송 목록",
            description = "로그인한 회원 본인의 방송 중 삭제되지 않은 것을 등록 시각 내림차순(같으면 ID 내림차순)으로 돌려준다.",
            security = @SecurityRequirement(name = ACCESS_SCHEME))
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "내 방송 한 페이지"),
            @ApiResponse(responseCode = "400", description = "page·size 범위 밖. code=COMMON_INVALID_INPUT",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "401", description = "인증 없음·세션 만료. code=AUTH_UNAUTHENTICATED",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    })
    ResponseEntity<MyBroadcastPageResponse> getMine(
            @Parameter(hidden = true) AuthenticatedMember me,
            @Parameter(description = PAGE_PARAM_DESC, example = "0") Integer page,
            @Parameter(description = SIZE_PARAM_DESC, example = "20") Integer size);

    @Operation(summary = "공개 방송 목록",
            description = "누구나 조회할 수 있다. 삭제되지 않은 LIVE·INTERRUPTED 방송만 LIVE 먼저, 같은 상태는 시작 시각 내림차순(같으면 "
                    + "ID 내림차순)으로 돌려준다. READY·ENDED 방송은 나오지 않는다. 검색어는 제목 부분 일치이고 대소문자를 구분하지 "
                    + "않으며, %·_·\\도 글자 그대로 찾는다. 같은 데이터에서는 페이지 경계가 안정적이지만, 요청 사이에 방송 상태가 "
                    + "바뀌면 페이지 사이에 중복·누락이 생길 수 있다.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "공개 방송 한 페이지"),
            @ApiResponse(responseCode = "400", description = "검색어 형식 오류 또는 page·size 범위 밖. code=COMMON_INVALID_INPUT",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "500", description = OWNER_MISSING_DESC,
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    })
    ResponseEntity<PublicBroadcastPageResponse> getPublicList(
            @Parameter(description = "제목 검색어(선택). 앞뒤 공백을 제거한 뒤 비면 검색하지 않는다. 1~150자, 제어·서식 문자 불가",
                    example = "개발")
            String keyword,
            @Parameter(description = PAGE_PARAM_DESC, example = "0") Integer page,
            @Parameter(description = SIZE_PARAM_DESC, example = "20") Integer size);
}
