package com.yhs.livestreaming.recording.app;

import com.yhs.livestreaming.recording.domain.RecordingFile;
import java.time.Instant;

/** 방송 폴더에서 본 녹화 파일의 현재 크기와 수정 시각. */
public record ObservedFile(RecordingFile file, long sizeBytes, Instant modifiedAt) {
}
