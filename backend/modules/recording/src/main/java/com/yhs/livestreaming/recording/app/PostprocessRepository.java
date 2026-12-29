package com.yhs.livestreaming.recording.app;

import java.util.List;

/** 후처리 대상과 결과의 저장소. */
public interface PostprocessRepository {

    record Candidate(long recordingId, long broadcastId) {
    }

    /** 후처리를 시작할 수 있는 녹화. 수집이 끝난 순서대로다. */
    List<Candidate> findProcessable();

    /** 녹화의 이전 결과·타임라인·공백을 지우고 새 것으로 바꾼다. 트랜잭션 안에서만 부른다. */
    void replaceResult(long recordingId, ProcessOutcome outcome);
}
