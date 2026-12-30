package com.yhs.livestreaming.recording.app;

import com.yhs.livestreaming.recording.domain.RecordingResult;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** 업로드·공개·정리 대상과 전체 용량의 저장소. */
public interface UploadRepository {

    /** 공개를 기다리는 결과. 수집이 끝난 순서대로다. */
    List<UploadJob> findUploadable();

    /** 공개했지만 로컬 정리가 끝나지 않은 결과. 정리 권한을 얻은 뒤 보류된 것도 든다(RC-D068). */
    List<UploadJob> findUncleaned();

    Optional<RecordingResult> findResult(long recordingId);

    /** 공개한 결과 전부. 로컬 정리가 끝난 것도 든다. */
    List<UploadJob> findPublished();

    /** 객체가 없다고 기록한 결과. */
    List<RecordingResult> findMissingObjects();

    /** 올리려는 객체를 장부에 적는다(RC-D064 (1)). 이미 있으면 만든 시각을 새로 적는다. */
    void recordObject(String objectKey, long recordingId, Instant now);

    /** 장부에 {@code recordedBefore} 전부터 있고, 그 녹화가 다른 객체로 공개돼 있는지(RC-D064 (2)). */
    boolean isUnusedObject(String objectKey, Instant recordedBefore);

    /** 장부에 있고, 그 녹화가 삭제·만료돼 물리 정리까지 마쳤는지(RC-D073 (3)). */
    boolean isPurgedObject(String objectKey);

    void markObjectDeleted(String objectKey, Instant now);

    /** 업로드 대기의 결과와, 객체를 가리키거나 지웠지만 객체가 남았을 수 있는 결과의 크기(RC-D055 (3)·RC-D062 (5)·RC-D071 (5)). */
    long sumStoredBytes();
}
