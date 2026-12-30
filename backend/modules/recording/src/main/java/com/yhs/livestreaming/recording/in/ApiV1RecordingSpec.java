package com.yhs.livestreaming.recording.in;

import com.yhs.livestreaming.global.auth.AuthenticatedMember;
import com.yhs.livestreaming.global.openapi.OpenApiConfig;
import com.yhs.livestreaming.recording.in.dto.RecordingDetailResponse;
import com.yhs.livestreaming.recording.in.dto.RecordingPageResponse;
import com.yhs.livestreaming.recording.in.dto.RecordingPlaybackResponse;
import com.yhs.livestreaming.recording.in.dto.RecordingStatusResponse;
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

/** 다시보기 API의 Swagger Spec(G-D008). 문서와 실제 응답이 같은지는 app 통합 테스트로 확인한다. */
@Tag(name = "Recording", description = "다시보기")
public interface ApiV1RecordingSpec {

    String PROBLEM_DETAIL_REF = "#/components/schemas/ProblemDetail";
    String PROBLEM_JSON = "application/problem+json";

    @Operation(summary = "다시보기 목록",
            description = "공개된 다시보기를 최근에 끝난 방송부터 조회한다. 로그인하지 않아도 된다. 삭제된 방송과 탈퇴한 방송자의 "
                    + "다시보기는 페이지를 읽은 뒤 뺀다. 그래서 전체 수(totalElements)와 전체 페이지 수에는 빠진 항목이 들어 있고, items가 size보다 "
                    + "적거나 비어도 뒤 페이지가 있을 수 있다. 끝까지 읽었는지는 totalPages로 판단한다.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "다시보기 한 페이지",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = RecordingPageResponse.class))),
            @ApiResponse(responseCode = "400", description = "page·size 범위 위반 또는 page×size 초과(code=COMMON_INVALID_INPUT), 숫자가 "
                    + "아니거나 범위를 넘는 page·size(code=COMMON_BAD_REQUEST)",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "500", description = "방송·회원 조회 장애 등 서버 오류. 빈 목록으로 바꾸지 않는다. code=COMMON_INTERNAL_ERROR",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    })
    RecordingPageResponse listRecordings(@Parameter(description = "페이지 번호(0부터, 기본 0)") Integer page,
                                         @Parameter(description = "페이지 크기(1~100, 기본 20)") Integer size);

    @Operation(summary = "방송의 다시보기",
            description = "방송 하나의 공개된 다시보기를 조회한다. 로그인하지 않아도 된다. 없거나 아직 공개하지 않았거나 만료됐으면 빈 목록이다. "
                    + "방송자가 탈퇴했어도 빈 목록이며, 전체 수에는 들어 있을 수 있다.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "다시보기 한 페이지",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = RecordingPageResponse.class))),
            @ApiResponse(responseCode = "400", description = "page·size 범위 위반 또는 page×size 초과(code=COMMON_INVALID_INPUT), 숫자가 "
                    + "아니거나 범위를 넘는 page·size, 범위를 넘는 방송 ID(code=COMMON_BAD_REQUEST)",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "404", description = "없거나 삭제된 방송. code=BROADCAST_NOT_FOUND",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "500", description = "방송·회원 조회 장애 등 서버 오류. 빈 목록으로 바꾸지 않는다. code=COMMON_INTERNAL_ERROR",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    })
    RecordingPageResponse listBroadcastRecordings(@Parameter(description = "방송 ID") long broadcastId,
                                                  @Parameter(description = "페이지 번호(0부터, 기본 0)") Integer page,
                                                  @Parameter(description = "페이지 크기(1~100, 기본 20)") Integer size);

    @Operation(summary = "다시보기 상세",
            description = "다시보기 하나와 타임라인을 조회한다. 로그인하지 않아도 된다. 타임라인은 영상 위치를 실제 시각으로 바꾸는 데 쓴다.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "다시보기 상세",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = RecordingDetailResponse.class))),
            @ApiResponse(responseCode = "400", description = "범위를 넘는 녹화 ID. code=COMMON_BAD_REQUEST",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "404", description = "없는 녹화, 공개 전·공개 보류·만료, 삭제된 방송, 탈퇴한 방송자. 이유는 구분하지 않는다. "
                    + "code=RECORDING_NOT_FOUND",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "500", description = "방송·회원 조회 장애 등 서버 오류. code=COMMON_INTERNAL_ERROR",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    })
    RecordingDetailResponse getRecording(@Parameter(description = "녹화 ID") long recordingId);

    @Operation(summary = "다시보기 삭제",
            description = "방송자가 다시보기만 지운다. 방송·채팅·댓글은 그대로다. 방송이 끝났으면 처리 중이거나 보류·실패·만료된 녹화도 지울 수 있고 되돌릴 수 "
                    + "없다. 지운 즉시 조회와 새 재생 URL 발급을 막고 영상 파일은 나중에 지운다. 이미 발급한 URL은 파일이 지워지거나 만료될 "
                    + "때까지 쓸 수 있다.",
            security = {@SecurityRequirement(name = OpenApiConfig.ACCESS_TOKEN_COOKIE_SCHEME),
                    @SecurityRequirement(name = OpenApiConfig.CSRF_HEADER_SCHEME)})
    @ApiResponses({
            @ApiResponse(responseCode = "204", description = "삭제함"),
            @ApiResponse(responseCode = "400", description = "범위를 넘는 녹화 ID. code=COMMON_BAD_REQUEST",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "401", description = "인증 없음·세션 만료. code=AUTH_UNAUTHENTICATED",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "403", description = "공개 중인 다른 회원의 다시보기(code=AUTH_ACCESS_DENIED), CSRF 토큰 "
                    + "없음·불일치(code=AUTH_CSRF_INVALID)",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "404", description = "없거나 이미 지운 녹화, 삭제된 방송, 볼 수 없는 다른 회원의 녹화. 이유는 구분하지 않는다. "
                    + "code=RECORDING_NOT_FOUND",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "409", description = "방송이 끝나지 않음. code=RECORDING_DELETE_NOT_ALLOWED",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "500", description = "서버 오류. code=COMMON_INTERNAL_ERROR",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "503", description = "로그인 세션 저장소 장애. code=AUTH_SESSION_STORE_UNAVAILABLE",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    })
    void deleteRecording(@Parameter(description = "녹화 ID") long recordingId,
                         @Parameter(hidden = true) AuthenticatedMember me);

    @Operation(summary = "재생 URL 발급",
            description = "영상을 재생할 서명 URL을 발급한다. 로그인하지 않아도 된다. 부를 때마다 볼 수 있는지와 파일이 있는지를 확인한다. URL은 최대 1시간 "
                    + "유효하고 다시보기 만료를 넘지 않는다. 방송이 삭제되거나 방송자가 탈퇴하면 새 URL은 발급하지 않지만, 이미 "
                    + "발급한 URL은 만료될 때까지 쓸 수 있다. "
                    + "응답은 캐시하지 않는다(Cache-Control: no-store).")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "재생 URL",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = RecordingPlaybackResponse.class))),
            @ApiResponse(responseCode = "400", description = "범위를 넘는 녹화 ID. code=COMMON_BAD_REQUEST",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "404", description = "없는 녹화, 공개 전·공개 보류·만료, 삭제된 방송, 탈퇴한 방송자. 이유는 구분하지 않는다"
                    + "(code=RECORDING_NOT_FOUND). 영상 파일이 Storage에 없음(code=RECORDING_FILE_NOT_FOUND)",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "500", description = "방송·회원 조회 장애 등 서버 오류. code=COMMON_INTERNAL_ERROR",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "503", description = "파일이 있는지 확인하지 못했거나 재생할 수 있는 URL을 만들지 못함"
                    + "(code=RECORDING_STORAGE_UNAVAILABLE) 또는 동시에 확인하는 요청이 한도에 참(code=RECORDING_PLAYBACK_BUSY). 잠시 뒤 다시 요청할 수 있다",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    })
    ResponseEntity<RecordingPlaybackResponse> issuePlaybackUrl(@Parameter(description = "녹화 ID") long recordingId);

    @Operation(summary = "내 방송의 녹화 상태",
            description = "방송자가 자기 방송의 녹화 상태와 이유를 조회한다. 다른 회원에게는 녹화가 있는지도 알리지 않는다. 응답은 캐시하지 않는다"
                    + "(Cache-Control: no-store).",
            security = @SecurityRequirement(name = OpenApiConfig.ACCESS_TOKEN_COOKIE_SCHEME))
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "녹화 상태",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = RecordingStatusResponse.class))),
            @ApiResponse(responseCode = "400", description = "범위를 넘는 방송 ID. code=COMMON_BAD_REQUEST",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "401", description = "인증 없음·세션 만료. code=AUTH_UNAUTHENTICATED",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "403", description = "방송자가 아님. code=AUTH_ACCESS_DENIED",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "404", description = "없거나 삭제된 방송(code=BROADCAST_NOT_FOUND), 녹화가 없는 방송(code=RECORDING_NOT_FOUND)",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "500", description = "서버 오류. code=COMMON_INTERNAL_ERROR",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "503", description = "로그인 세션 저장소 장애. code=AUTH_SESSION_STORE_UNAVAILABLE",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    })
    ResponseEntity<RecordingStatusResponse> getRecordingStatus(@Parameter(description = "방송 ID") long broadcastId,
                                                               @Parameter(hidden = true) AuthenticatedMember me);
}
