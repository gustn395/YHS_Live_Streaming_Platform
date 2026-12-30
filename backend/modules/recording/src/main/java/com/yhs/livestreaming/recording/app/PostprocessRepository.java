package com.yhs.livestreaming.recording.app;

import com.yhs.livestreaming.recording.domain.RecordingGap;
import com.yhs.livestreaming.recording.domain.TimelineEntry;
import java.time.Instant;
import java.util.List;

/** 후처리 대상과 결과의 저장소. */
public interface PostprocessRepository {

    record Candidate(long recordingId, long broadcastId, long ownerId) {
    }

    /** 지금 후처리를 시작할 수 있는 녹화. 처음 하는 것이 먼저고 재시도가 뒤다. 그 안에서는 수집이 끝난 순서대로다. */
    List<Candidate> findProcessable(Instant now);

    /** 처리 중으로 남아 있는 녹화. */
    List<Long> findProcessing();

    /** 공개한 녹화에 늦게 온 파일 가운데 마감했고 아직 판정하지 않은 것. 중지한 녹화의 늦은 파일은 병합 대상이 아니라 뺀다. */
    List<LateFile> findLateFiles();

    List<TimelineEntry> findTimeline(long recordingId);

    List<RecordingGap> findGaps(long recordingId);

    void addGaps(List<RecordingGap> gaps);

    /** 이 경로를 가리키는 결과가 있는지. */
    boolean isResultFile(String relativePath);

    /** 녹화의 이전 결과·타임라인·공백을 지우고 새 것으로 바꾼다. 트랜잭션 안에서만 부른다. */
    void replaceResult(long recordingId, ProcessOutcome outcome);
}
