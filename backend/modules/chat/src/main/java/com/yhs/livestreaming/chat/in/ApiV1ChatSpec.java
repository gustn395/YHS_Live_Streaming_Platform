package com.yhs.livestreaming.chat.in;

import com.yhs.livestreaming.chat.in.dto.ChatConnectionCountResponse;
import com.yhs.livestreaming.chat.in.dto.ChatHistoryResponse;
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
import java.time.Instant;
import org.springframework.http.ResponseEntity;

/**
 * 채팅 REST API의 Swagger Spec(원문 4.6, G-D008). 컨트롤러가 이 인터페이스를 구현하고, 문서와 실제 응답이 같은지는 통합 테스트로
 * 확인한다. STOMP 계약은 여기에 두지 않는다(stomp-protocol.md, CH-D001).
 */
@Tag(name = "Chat", description = "채팅 기록 조회·메시지 삭제·접속자 수")
public interface ApiV1ChatSpec {

    String PROBLEM_DETAIL_REF = "#/components/schemas/ProblemDetail";
    String PROBLEM_JSON = "application/problem+json";
    String ACCESS_SCHEME = OpenApiConfig.ACCESS_TOKEN_COOKIE_SCHEME;
    String CSRF_SCHEME = OpenApiConfig.CSRF_HEADER_SCHEME;

    @Operation(summary = "채팅 기록 조회",
            description = "누구나 조회할 수 있다. 방송의 메시지를 messageId 내림차순(최신 먼저)으로 돌려주고, 응답의 nextCursor를 "
                    + "다음 요청의 before로 넘기면 더 오래된 페이지를 받는다. 논리 삭제된 메시지와 보관기간(기본 30일)이 지난 메시지는 "
                    + "나오지 않는다. LIVE·INTERRUPTED·ENDED 방송은 기록을, READY 방송은 빈 목록을 준다. 같은 커서는 조회 대상 "
                    + "데이터가 같을 때 같은 결과를 준다. 페이지 사이에 새 메시지가 저장돼도 더 오래된 방향 조회에는 중복·누락이 없지만, "
                    + "기존 메시지가 삭제·만료되면 결과가 달라질 수 있다. after를 주면 그 messageId보다 큰 메시지를 오름차순으로 "
                    + "돌려주고, 이때 nextCursor는 다음 요청의 after로 넘긴다(재연결 뒤 누락 복구). 여러 페이지는 한 시점의 "
                    + "스냅샷이 아니며 messageId는 방송 안에서 연속하지 않는다. from을 주면 createdAt이 그 시각 이후(같은 시각 포함)인 "
                    + "메시지 중 messageId가 가장 작은 것부터 오름차순으로 돌려주고, 이때도 nextCursor는 다음 요청의 after로 넘긴다"
                    + "(다시보기의 채팅). 시작 위치는 서버가 그것을 찾는 시점의 메시지로 정한다. "
                    + "from은 시작 위치만 정하고 정렬은 messageId다. 서버 시각이 뒤로 조정된 적이 있으면 from보다 이른 "
                    + "메시지가 섞이거나 createdAt이 커지는 순서가 아닐 수 있다. 끝 시각은 받지 않는다.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "채팅 기록 한 페이지"),
            @ApiResponse(responseCode = "400", description = "size·before·after가 범위 밖·빈 값·숫자가 아님, "
                    + "from이 빈 값·다른 형식·없는 날짜나 시각임, 또는 before·after·from 중 둘 이상을 함께 씀. code=COMMON_INVALID_INPUT",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "404", description = "없는 방송 또는 삭제된 방송. code=BROADCAST_NOT_FOUND",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "500", description = "메시지 작성자 회원을 찾을 수 없음(데이터 손상, CH-D014). "
                    + "code=COMMON_INTERNAL_ERROR",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "503", description = "from 조회의 동시 실행 한도 초과. from을 준 요청에만 나온다. 기다리지 않고 거부하며 "
                    + "잠시 뒤 다시 조회할 수 있다. 곧바로 되풀이하지 않는다. code=CHAT_HISTORY_BUSY",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    })
    ResponseEntity<ChatHistoryResponse> getHistory(
            @Parameter(description = "방송 ID", example = "10") long broadcastId,
            @Parameter(description = "이 messageId보다 작은(더 오래된) 메시지만(선택, 1 이상). 없으면 최신부터", example = "1001")
            Long before,
            @Parameter(description = "이 messageId보다 큰(더 새로운) 메시지만 오름차순으로(선택, 0 이상). before와 함께 쓸 수 없다. "
                    + "가장 큰 messageId 이상이면 빈 목록", example = "1001")
            Long after,
            @Parameter(description = "createdAt이 이 시각 이후(같은 시각 포함)인 메시지부터(선택). Z로 끝나는 UTC 시각이고 초는 필수, 소수 초는 "
                    + "9자리까지다. 마이크로초 아래는 버린다. before·after와 함께 쓸 수 없다. 이후 메시지가 없으면 빈 목록",
                    example = "2026-12-27T08:10:00Z")
            Instant from,
            @Parameter(description = "페이지 크기(1~100, 기본 30)", example = "30") Integer size);

    @Operation(summary = "채팅 접속자 수 조회",
            description = "누구나 조회할 수 있다. 방송 채팅을 지금 구독 중인 연결 수이며 사람 수나 시청자 수가 아니다. 같은 사람이 탭을 "
                    + "두 개 열면 2이고 비로그인 연결도 센다. 방송 상태와 관계없이 실제 값을 준다. 값은 조금 늦게 반영되며, 서버 재시작이나 "
                    + "저장소 장애 뒤에는 잠시 실제보다 많거나 적을 수 있다. 지금 집계할 수 없으면 connectionCount가 null이다.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "채팅 접속자 수. 집계할 수 없으면 connectionCount가 null"),
            @ApiResponse(responseCode = "400", description = "방송 ID가 범위 밖. code=COMMON_INVALID_INPUT",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "404", description = "없는 방송 또는 삭제된 방송. code=BROADCAST_NOT_FOUND",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    })
    ResponseEntity<ChatConnectionCountResponse> getConnectionCount(
            @Parameter(description = "방송 ID", example = "10") long broadcastId);

    // 두 요구사항은 애너테이션만으로는 "또는"으로 나가므로 ChatOpenApiConfig가 "쿠키 그리고 CSRF" 하나로 합친다
    @Operation(summary = "채팅 메시지 삭제",
            description = "작성자와 그 방송 소유자만 지울 수 있다(관리자 역할만으로는 지울 수 없다). 논리 삭제이며 지운 메시지는 기록 조회에 "
                    + "나오지 않는다. 방송이 종료된 뒤에도 지울 수 있다. 이미 지운 메시지를 다시 지워도 204이고 아무것도 바꾸지 "
                    + "않는다. 실제로 지운 요청만 커밋 뒤 채팅 Topic에 MESSAGE_DELETED를 한 번 발행하며 수신은 보장하지 않는다.",
            security = {@SecurityRequirement(name = ACCESS_SCHEME), @SecurityRequirement(name = CSRF_SCHEME)})
    @ApiResponses({
            @ApiResponse(responseCode = "204", description = "삭제 성공 또는 이미 삭제된 메시지", content = @Content),
            @ApiResponse(responseCode = "400", description = "방송 ID·메시지 ID가 범위 밖. code=COMMON_INVALID_INPUT",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "401", description = "인증 없음·세션 만료. code=AUTH_UNAUTHENTICATED",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "403", description = "작성자도 방송 소유자도 아님(AUTH_ACCESS_DENIED) 또는 CSRF "
                    + "실패(AUTH_CSRF_INVALID)",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "404", description = "없는 방송 또는 삭제된 방송(BROADCAST_NOT_FOUND), 없는 메시지·다른 "
                    + "방송의 메시지·보관기간이 지난 메시지(CHAT_MESSAGE_NOT_FOUND)",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "503", description = "인증 저장소 장애. code=AUTH_SESSION_STORE_UNAVAILABLE",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    })
    ResponseEntity<Void> delete(
            @Parameter(description = "방송 ID", example = "10") long broadcastId,
            @Parameter(description = "지울 메시지 ID", example = "1001") long messageId,
            @Parameter(hidden = true) AuthenticatedMember me);
}
