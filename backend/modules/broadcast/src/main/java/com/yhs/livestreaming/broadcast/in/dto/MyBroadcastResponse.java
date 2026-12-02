package com.yhs.livestreaming.broadcast.in.dto;

import com.yhs.livestreaming.broadcast.domain.Broadcast;
import com.yhs.livestreaming.broadcast.domain.BroadcastStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;

/** 내 방송 목록의 항목(BC-D025): 상세 필드에서 ownerNickname을 뺀 것. */
@Schema(description = "내 방송 항목")
public record MyBroadcastResponse(
        @Schema(description = "방송 ID", example = "10") long id,
        @Schema(description = "방송자 회원 ID(본인)", example = "3") long ownerId,
        @Schema(description = "제목", example = "개발 라이브") String title,
        @Schema(description = "설명(없으면 null)") String description,
        @Schema(description = "방송 상태") BroadcastStatus status,
        @Schema(description = "최초 시작 시각(READY면 null)") Instant startedAt,
        @Schema(description = "최근 비정상 중단 시각") Instant interruptedAt,
        @Schema(description = "서버 기준 재연결 마감 시각. 비정상 중단 때 정해지고 재연결하면 비며, 중단 상태에서 종료하면 ENDED에도 남는다. 재연결은 status가 INTERRUPTED이고 이 시각 전일 때만 가능하다") Instant reconnectDeadlineAt,
        @Schema(description = "종료 시각") Instant endedAt,
        @Schema(description = "등록 시각") Instant createdAt) {

    public static MyBroadcastResponse from(Broadcast b) {
        return new MyBroadcastResponse(b.getId(), b.getOwnerId(), b.getTitle(), b.getDescription(), b.getStatus(),
                b.getStartedAt(), b.getInterruptedAt(), b.getReconnectDeadlineAt(), b.getEndedAt(), b.getCreatedAt());
    }
}
