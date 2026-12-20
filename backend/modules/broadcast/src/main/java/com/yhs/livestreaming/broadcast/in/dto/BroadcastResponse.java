package com.yhs.livestreaming.broadcast.in.dto;

import com.yhs.livestreaming.broadcast.app.BroadcastDetail;
import com.yhs.livestreaming.broadcast.domain.Broadcast;
import com.yhs.livestreaming.broadcast.domain.BroadcastStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;

/** 방송 상세(BC-D026). broadcast 소유 데이터만 담고(BC-D013) 송출 경로 식별자는 넣지 않는다(BC-D006). */
@Schema(description = "방송 상세")
public record BroadcastResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "방송 ID", example = "10") long id,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "방송자 회원 ID", example = "3") long ownerId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "방송자 닉네임(탈퇴 회원은 member가 정한 표시값)", example = "개발자") String ownerNickname,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "제목", example = "개발 라이브") String title,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "설명(없으면 null)", example = "Spring Boot 프로젝트 개발 방송", nullable = true) String description,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "방송 상태") BroadcastStatus status,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "최초 시작 시각(READY면 null)", nullable = true) Instant startedAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "최근 비정상 중단 시각", nullable = true) Instant interruptedAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "서버 기준 재연결 마감 시각. 비정상 중단 때 정해지고 재연결하면 비며, 중단 상태에서 종료하면 ENDED에도 남는다. 재연결은 status가 INTERRUPTED이고 이 시각 전일 때만 가능하다", nullable = true)
        Instant reconnectDeadlineAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "종료 시각", nullable = true) Instant endedAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "등록 시각") Instant createdAt) {

    public static BroadcastResponse from(BroadcastDetail detail) {
        Broadcast b = detail.broadcast();
        return new BroadcastResponse(b.getId(), b.getOwnerId(), detail.ownerNickname(), b.getTitle(),
                b.getDescription(), b.getStatus(), b.getStartedAt(), b.getInterruptedAt(), b.getReconnectDeadlineAt(),
                b.getEndedAt(), b.getCreatedAt());
    }
}
