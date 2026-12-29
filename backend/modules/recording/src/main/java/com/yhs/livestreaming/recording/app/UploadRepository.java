package com.yhs.livestreaming.recording.app;

import com.yhs.livestreaming.recording.domain.RecordingResult;
import java.util.List;
import java.util.Optional;

/** 업로드·공개·정리 대상과 전체 용량의 저장소. */
public interface UploadRepository {

    /** 공개를 기다리는 결과. 수집이 끝난 순서대로다. */
    List<UploadJob> findUploadable();

    /** 공개했지만 로컬 정리가 끝나지 않은 결과. */
    List<UploadJob> findUncleaned();

    Optional<RecordingResult> findResult(long recordingId);

    /** 업로드 대기와 공개를 합한 결과 파일의 크기(RC-D055 (3)). */
    long sumStoredBytes();
}
