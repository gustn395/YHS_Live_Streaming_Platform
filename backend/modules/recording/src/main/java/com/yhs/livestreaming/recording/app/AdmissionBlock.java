package com.yhs.livestreaming.recording.app;

import com.yhs.livestreaming.recording.domain.RecordingFile;
import com.yhs.livestreaming.recording.domain.StopReason;
import java.util.Set;

/**
 * 신규 제한 하나의 판정 정보. 셋은 항상 같은 제한의 것이다.
 *
 * @param since    제한이 시작된 때(단조 시계)
 * @param existing 제한 전에 시작했을 수 있는 파일의 상대 경로. 아직 모으지 못했으면 null이고, 빈 목록과 다르다
 */
public record AdmissionBlock(StopReason reason, long since, Set<String> existing) {

    /** 제한이 시작된 뒤에 만들어진 파일임을 목록으로 확인했는지(RC-D035 (8)). */
    public boolean isCreatedAfter(RecordingFile file) {
        return existing != null && !existing.contains(file.relativePath());
    }
}
