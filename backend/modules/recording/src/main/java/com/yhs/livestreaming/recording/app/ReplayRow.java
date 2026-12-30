package com.yhs.livestreaming.recording.app;

import com.yhs.livestreaming.recording.domain.StopReason;
import java.time.Instant;

/**
 * 만료되지 않은 공개 녹화의 저장 값. 방송 삭제와 방송자 탈퇴는 아직 보지 않은 것이라 이것만으로 공개하지 않는다(RC-D080).
 *
 * @param broadcastEndedAt 만료의 기준 시각
 * @param stopReason       녹화를 도중에 멈췄으면 그 이유. null이 아니면 "일부 녹화"다
 * @param objectKey        Storage의 객체 이름. 응답과 로그에 내보내지 않는다
 */
public record ReplayRow(long recordingId, long broadcastId, long ownerId, Instant broadcastEndedAt, long durationMs,
                        StopReason stopReason, String objectKey) {
}
