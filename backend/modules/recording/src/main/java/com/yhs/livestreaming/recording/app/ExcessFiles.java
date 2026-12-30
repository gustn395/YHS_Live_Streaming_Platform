package com.yhs.livestreaming.recording.app;

import com.yhs.livestreaming.recording.domain.Inclusion;
import com.yhs.livestreaming.recording.domain.Recording;
import com.yhs.livestreaming.recording.domain.RecordingSegment;
import java.time.Instant;
import org.springframework.stereotype.Component;

/**
 * 초과 파일의 삭제(RC-D034, RC-D063 (1)). 주기 검사와 대사가 함께 쓴다. 마감한 때와 크기·수정 시각이 같은지 삭제 직전에 다시 보고, 그 사이
 * 바뀌었으면 마감을 취소한다. 두 스레드가 같은 파일을 지워도 결과가 같다.
 */
@Component
public class ExcessFiles {

    private final RecordingFiles files;
    private final RecordingRepository recordings;
    private final RecordingStore store;

    public ExcessFiles(RecordingFiles files, RecordingRepository recordings, RecordingStore store) {
        this.files = files;
        this.recordings = recordings;
        this.store = store;
    }

    /** @return 지우지 못한 파일이 있으면 false */
    boolean delete(Recording recording) {
        boolean done = true;
        for (RecordingSegment segment : recordings.findSegments(recording.getId())) {
            if (!isUndeleted(recording, segment) || !segment.isClosed()) {
                continue;
            }
            Instant closedAt = segment.getClosedAt();
            switch (files.delete(segment.getRelativePath(), segment.getSizeBytes(), segment.getModifiedAt())) {
                case DELETED, MISSING -> store.markExcessDeleted(recording.getId(), segment.getRelativePath());
                case CHANGED -> {
                    FileLookup now = files.find(segment.getRelativePath());
                    if (now.isFound()) {
                        store.reopenIfChanged(recording.getId(), segment.getRelativePath(), now, closedAt);
                    }
                }
                case FAILED -> done = false;
            }
        }
        return done;
    }

    static boolean isUndeleted(Recording recording, RecordingSegment segment) {
        return recording.inclusionOf(segment) == Inclusion.EXCESS && segment.getExcessDeletedAt() == null;
    }
}
