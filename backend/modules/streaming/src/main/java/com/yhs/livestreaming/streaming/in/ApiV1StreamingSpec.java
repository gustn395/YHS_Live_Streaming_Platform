package com.yhs.livestreaming.streaming.in;

import com.yhs.livestreaming.global.auth.AuthenticatedMember;
import com.yhs.livestreaming.global.openapi.OpenApiConfig;
import com.yhs.livestreaming.streaming.in.dto.StreamPlaybackResponse;
import com.yhs.livestreaming.streaming.in.dto.StreamStartResponse;
import com.yhs.livestreaming.streaming.in.dto.StreamStatusResponse;
import com.yhs.livestreaming.streaming.in.dto.StreamStopResponse;
import com.yhs.livestreaming.streaming.in.dto.ViewerCountResponse;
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

/**
 * 송출 제어·공개 시청 정보 API의 Swagger Spec(원문 4.4, G-D008). 컨트롤러가 이 인터페이스를 구현한다. 송출 준비·재연결·종료는 Access 쿠키와 CSRF 헤더
 * ({@code X-XSRF-TOKEN}, G-D014)가 모두 필요하고, 재생 정보·송출 상태는 공개다.
 */
@Tag(name = "Streaming", description = "송출 준비·재연결·종료·시청 정보")
public interface ApiV1StreamingSpec {

    String PROBLEM_DETAIL_REF = "#/components/schemas/ProblemDetail";
    String PROBLEM_JSON = "application/problem+json";

    // 두 요구사항은 애너테이션만으로는 "또는"으로 나가므로 StreamingOpenApiConfig가 "쿠키 그리고 CSRF" 하나로 합친다
    @Operation(summary = "송출 준비",
            description = "본인의 READY 방송에 송출 세션을 만들고 1회용 송출 자격증명과 WHIP 송출 주소를 돌려준다. 자격증명은 이 응답에만 "
                    + "있고(Cache-Control: no-store) 서버는 해시만 저장한다. 만료(기본 300초) 전에 한 번 송출 연결을 시작할 수 있다. "
                    + "이 요청은 방송을 LIVE로 바꾸지 않는다. 송출 연결 전 세션이 있으면 그 세션을 닫고 새로 만든다.",
            security = {@SecurityRequirement(name = OpenApiConfig.ACCESS_TOKEN_COOKIE_SCHEME),
                    @SecurityRequirement(name = OpenApiConfig.CSRF_HEADER_SCHEME)})
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "송출 준비 결과",
                    headers = @Header(name = "Cache-Control", description = "no-store", schema = @Schema(type = "string")),
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = StreamStartResponse.class))),
            @ApiResponse(responseCode = "400", description = "방송 ID가 처리할 수 있는 숫자 범위를 넘음. code=COMMON_BAD_REQUEST",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "401", description = "인증 없음·세션 만료. code=AUTH_UNAUTHENTICATED",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "403", description = "타인 방송·활성 회원 아님(AUTH_ACCESS_DENIED) 또는 CSRF 실패(AUTH_CSRF_INVALID)",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "404", description = "없는 방송 또는 삭제된 방송. code=BROADCAST_NOT_FOUND",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "409", description = "READY가 아닌 방송(STREAM_NOT_STARTABLE), 송출 연결이 진행 중인 세션 있음"
                    + "(STREAM_SESSION_IN_USE, 연결이 끊긴 세션은 자격증명 만료 뒤 다시 요청 가능), 동시 요청 경쟁(STREAM_SESSION_CONFLICT, "
                    + "다시 요청 가능)",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "503", description = "방송 서버에 연결할 수 없어 기존 송출의 상태를 확인하지 못함. 기존 송출 세션은 "
                    + "그대로이며 잠시 뒤 다시 요청 가능. code=MEDIA_SERVER_UNAVAILABLE",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    })
    ResponseEntity<StreamStartResponse> start(@Parameter(description = "방송 ID", example = "10") long id,
                                              @Parameter(hidden = true) AuthenticatedMember me);

    @Operation(summary = "재연결",
            description = "본인의 INTERRUPTED 방송에 재연결 마감 전까지 새 송출 세션을 만들고, 송출 준비와 같은 형식으로 1회용 송출 자격증명과 "
                    + "WHIP 송출 주소를 돌려준다. 이 요청은 방송을 LIVE로 바꾸지 않고, 새 송출이 확인되면 LIVE가 된다. 마감은 자격증명 "
                    + "만료와 별개이며 송출 연결 때와 송출 확인 때 다시 확인한다. 끊김을 감지하기 전(LIVE)에는 거부되므로 INTERRUPTED가 된 "
                    + "뒤 다시 요청한다.",
            security = {@SecurityRequirement(name = OpenApiConfig.ACCESS_TOKEN_COOKIE_SCHEME),
                    @SecurityRequirement(name = OpenApiConfig.CSRF_HEADER_SCHEME)})
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "재연결 준비 결과",
                    headers = @Header(name = "Cache-Control", description = "no-store", schema = @Schema(type = "string")),
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = StreamStartResponse.class))),
            @ApiResponse(responseCode = "400", description = "방송 ID가 처리할 수 있는 숫자 범위를 넘음. code=COMMON_BAD_REQUEST",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "401", description = "인증 없음·세션 만료. code=AUTH_UNAUTHENTICATED",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "403", description = "타인 방송·활성 회원 아님(AUTH_ACCESS_DENIED) 또는 CSRF 실패(AUTH_CSRF_INVALID)",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "404", description = "없는 방송 또는 삭제된 방송. code=BROADCAST_NOT_FOUND",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "409", description = "INTERRUPTED가 아닌 방송(STREAM_NOT_RECONNECTABLE), 재연결 마감 경과"
                    + "(STREAM_RECONNECT_EXPIRED), 송출 중이거나 연결 상태를 확인할 수 없는 세션 있음(STREAM_SESSION_IN_USE), 동시 요청 "
                    + "경쟁(STREAM_SESSION_CONFLICT, 다시 요청 가능)",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "503", description = "방송 서버에 연결할 수 없어 기존 송출의 상태를 확인하지 못함. 기존 송출 세션은 "
                    + "그대로이며 잠시 뒤 다시 요청 가능. code=MEDIA_SERVER_UNAVAILABLE",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    })
    ResponseEntity<StreamStartResponse> reconnect(@Parameter(description = "방송 ID", example = "10") long id,
                                                  @Parameter(hidden = true) AuthenticatedMember me);

    @Operation(summary = "종료",
            description = "본인의 LIVE·INTERRUPTED 방송을 ENDED로 바꾸고 남은 송출 연결을 끊는다. 이미 ENDED여도 200이며 남은 연결을 다시 끊는다. "
                    + "송출 연결을 끊지 못해도 방송은 ENDED로 남고 mediaStopped가 false이므로, 그때는 다시 요청한다.",
            security = {@SecurityRequirement(name = OpenApiConfig.ACCESS_TOKEN_COOKIE_SCHEME),
                    @SecurityRequirement(name = OpenApiConfig.CSRF_HEADER_SCHEME)})
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "종료 결과",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = StreamStopResponse.class))),
            @ApiResponse(responseCode = "400", description = "방송 ID가 처리할 수 있는 숫자 범위를 넘음. code=COMMON_BAD_REQUEST",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "401", description = "인증 없음·세션 만료. code=AUTH_UNAUTHENTICATED",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "403", description = "타인 방송(AUTH_ACCESS_DENIED) 또는 CSRF 실패(AUTH_CSRF_INVALID)",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "404", description = "없는 방송 또는 삭제된 방송. code=BROADCAST_NOT_FOUND",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "409", description = "아직 시작하지 않은 방송(STREAM_NOT_STOPPABLE), 동시 요청 "
                    + "경쟁(STREAM_SESSION_CONFLICT, 다시 요청 가능)",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    })
    ResponseEntity<StreamStopResponse> stop(@Parameter(description = "방송 ID", example = "10") long id,
                                            @Parameter(hidden = true) AuthenticatedMember me);

    @Operation(summary = "재생 정보",
            description = "누구나 조회할 수 있다. 방송이 있으면 상태와 관계없이 200이고, WHEP 재생 주소는 LIVE·INTERRUPTED일 때만 준다. "
                    + "주소가 있어도 실제 재생 가능을 보장하지 않는다.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "재생 정보",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = StreamPlaybackResponse.class))),
            @ApiResponse(responseCode = "400", description = "방송 ID가 처리할 수 있는 숫자 범위를 넘음. code=COMMON_BAD_REQUEST",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "404", description = "없는 방송 또는 삭제된 방송. code=BROADCAST_NOT_FOUND",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    })
    ResponseEntity<StreamPlaybackResponse> getPlayback(@Parameter(description = "방송 ID", example = "10") long id);

    @Operation(summary = "송출 상태",
            description = "누구나 조회할 수 있다. 방송 상태와 송출 확인 여부(publishConfirmed)를 돌려준다. publishConfirmed는 서버에 기록된 "
                    + "유효 송출 세션이 ACTIVE인지만 뜻하고 실제 연결·재생 가능 여부를 보장하지 않는다. 두 값은 일시적으로 다를 수 있다.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "송출 상태",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = StreamStatusResponse.class))),
            @ApiResponse(responseCode = "400", description = "방송 ID가 처리할 수 있는 숫자 범위를 넘음. code=COMMON_BAD_REQUEST",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "404", description = "없는 방송 또는 삭제된 방송. code=BROADCAST_NOT_FOUND",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    })
    ResponseEntity<StreamStatusResponse> getStreamStatus(@Parameter(description = "방송 ID", example = "10") long id);

    @Operation(summary = "시청자 수",
            description = "누구나 조회할 수 있다. 연결이 성립한 시청(WHEP) 연결 수이고 사람 수가 아니다. 채팅 접속자 수와 별개다. 서버가 짧게 "
                    + "캐시하므로 연결·종료가 늦게 반영될 수 있다. LIVE·INTERRUPTED가 아닌 방송은 0이고, 미디어 서버에서 집계할 수 없으면 "
                    + "viewerCount가 null이다(오류 응답이 아니다).")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "시청자 수",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = ViewerCountResponse.class))),
            @ApiResponse(responseCode = "400", description = "방송 ID가 처리할 수 있는 숫자 범위를 넘음. code=COMMON_BAD_REQUEST",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "404", description = "없는 방송 또는 삭제된 방송. code=BROADCAST_NOT_FOUND",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    })
    ResponseEntity<ViewerCountResponse> getViewerCount(@Parameter(description = "방송 ID", example = "10") long id);
}
