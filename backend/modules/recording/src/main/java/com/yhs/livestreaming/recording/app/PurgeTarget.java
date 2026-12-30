package com.yhs.livestreaming.recording.app;

/** 파일과 객체를 지울 녹화 하나. */
public record PurgeTarget(long recordingId, String streamPathId) {
}
