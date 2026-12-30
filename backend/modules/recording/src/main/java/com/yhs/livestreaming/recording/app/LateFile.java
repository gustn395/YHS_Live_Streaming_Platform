package com.yhs.livestreaming.recording.app;

import com.yhs.livestreaming.recording.domain.RecordingSegment;

/** 공개한 뒤에 나타나 마감됐고 아직 유실을 판정하지 않은 파일(RC-D062). */
public record LateFile(long recordingId, long broadcastId, String streamPathId, RecordingSegment segment) {
}
