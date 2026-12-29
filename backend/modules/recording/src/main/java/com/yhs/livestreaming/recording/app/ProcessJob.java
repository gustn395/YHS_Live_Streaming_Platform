package com.yhs.livestreaming.recording.app;

import com.yhs.livestreaming.recording.domain.RecordingSegment;
import java.time.Instant;
import java.util.List;

/**
 * 선점한 후처리 작업.
 *
 * @param token           이 작업만의 값. 결과 파일 이름과 확정 때의 소유권 확인에 쓴다
 * @param segments        선점할 때의 병합 대상. 시작 순서대로이고 초과 파일은 없다
 * @param stopRequestedAt 정책에 따라 녹화를 멈췄으면 그 요청 시각
 * @param stopAppliedAt   그 요청이 적용된 시각
 */
public record ProcessJob(long recordingId, long broadcastId, String streamPathId, String token,
                         List<RecordingSegment> segments, Instant stopRequestedAt, Instant stopAppliedAt) {
}
