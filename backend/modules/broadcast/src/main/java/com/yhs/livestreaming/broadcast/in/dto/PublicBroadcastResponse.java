package com.yhs.livestreaming.broadcast.in.dto;

import com.yhs.livestreaming.broadcast.app.BroadcastDetail;
import com.yhs.livestreaming.broadcast.domain.Broadcast;
import com.yhs.livestreaming.broadcast.domain.BroadcastStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;

/** 공개 목록의 항목(BC-D033): 상세 필드에서 description을 뺀 것. 송출 경로 식별자는 넣지 않는다(BC-D006). */
@Schema(description = "공개 방송 목록 항목")
public record PublicBroadcastResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "방송 ID", example = "10") long id,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "방송자 회원 ID", example = "3") long ownerId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "방송자 닉네임", example = "방송자") String ownerNickname,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "제목", example = "개발 라이브") String title,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "방송 상태. 공개 목록에는 LIVE·INTERRUPTED만 나온다") BroadcastStatus status,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "최초 시작 시각") Instant startedAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "최근 비정상 중단 시각", nullable = true) Instant interruptedAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "서버 기준 재연결 마감 시각. INTERRUPTED일 때 있고, 재연결은 이 시각 전일 때만 가능하다", nullable = true) Instant reconnectDeadlineAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "종료 시각(공개 목록에서는 늘 null)", nullable = true) Instant endedAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "등록 시각") Instant createdAt) {

    public static PublicBroadcastResponse from(BroadcastDetail detail) {
        Broadcast b = detail.broadcast();
        return new PublicBroadcastResponse(b.getId(), b.getOwnerId(), detail.ownerNickname(), b.getTitle(),
                b.getStatus(), b.getStartedAt(), b.getInterruptedAt(), b.getReconnectDeadlineAt(), b.getEndedAt(),
                b.getCreatedAt());
    }
}
