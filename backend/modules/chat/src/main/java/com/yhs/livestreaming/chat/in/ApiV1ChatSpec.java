package com.yhs.livestreaming.chat.in;

import com.yhs.livestreaming.chat.in.dto.ChatHistoryResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;

/**
 * 채팅 REST API의 Swagger Spec(원문 4.6, G-D008). 컨트롤러가 이 인터페이스를 구현하고, 문서와 실제 응답이 같은지는 통합 테스트로
 * 확인한다. STOMP 계약은 여기에 두지 않는다(stomp-protocol.md, CH-D001).
 */
@Tag(name = "Chat", description = "채팅 기록 조회")
public interface ApiV1ChatSpec {

    String PROBLEM_DETAIL_REF = "#/components/schemas/ProblemDetail";
    String PROBLEM_JSON = "application/problem+json";

    @Operation(summary = "채팅 기록 조회",
            description = "누구나 조회할 수 있다. 방송의 메시지를 messageId 내림차순(최신 먼저)으로 돌려주고, 응답의 nextCursor를 "
                    + "다음 요청의 before로 넘기면 더 오래된 페이지를 받는다. 논리 삭제된 메시지와 보관기간(기본 30일)이 지난 메시지는 "
                    + "나오지 않는다. LIVE·INTERRUPTED·ENDED 방송은 기록을, READY 방송은 빈 목록을 준다. 같은 커서는 조회 대상 "
                    + "데이터가 같을 때 같은 결과를 준다. 페이지 사이에 새 메시지가 저장돼도 더 오래된 방향 조회에는 중복·누락이 없지만, "
                    + "기존 메시지가 삭제·만료되면 결과가 달라질 수 있다.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "채팅 기록 한 페이지"),
            @ApiResponse(responseCode = "400", description = "size·before 범위 밖 또는 숫자가 아님. code=COMMON_INVALID_INPUT",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "404", description = "없는 방송 또는 삭제된 방송. code=BROADCAST_NOT_FOUND",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF))),
            @ApiResponse(responseCode = "500", description = "메시지 작성자 회원을 찾을 수 없음(데이터 손상, CH-D014). "
                    + "code=COMMON_INTERNAL_ERROR",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(ref = PROBLEM_DETAIL_REF)))
    })
    ResponseEntity<ChatHistoryResponse> getHistory(
            @Parameter(description = "방송 ID", example = "10") long broadcastId,
            @Parameter(description = "이 messageId보다 작은(더 오래된) 메시지만(선택, 1 이상). 없으면 최신부터", example = "1001")
            Long before,
            @Parameter(description = "페이지 크기(1~100, 기본 30)", example = "30") Integer size);
}
