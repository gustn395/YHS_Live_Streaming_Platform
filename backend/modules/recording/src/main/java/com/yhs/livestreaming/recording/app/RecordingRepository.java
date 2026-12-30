package com.yhs.livestreaming.recording.app;

import com.yhs.livestreaming.recording.domain.Recording;
import com.yhs.livestreaming.recording.domain.RecordingSegment;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** 녹화·구간 저장소. {@code lock*}과 저장은 트랜잭션 안에서만 부른다. */
public interface RecordingRepository {

    /** 방송의 녹화가 없을 때만 넣는다. 동시에 불러도 하나만 들어간다(RC-D027 (1)). */
    void insertIfAbsent(Recording recording);

    Optional<Recording> findByBroadcastId(long broadcastId);

    /** 주어진 방송 가운데 녹화가 있는 방송. */
    Set<Long> findRecordedBroadcastIds(Collection<Long> broadcastIds);

    Optional<Recording> findById(long id);

    /** 녹화 폴더 이름으로 찾는다. */
    Optional<Recording> findByStreamPathId(String streamPathId);

    Optional<Recording> lockByBroadcastId(long broadcastId);

    Optional<Recording> lockById(long id);

    /** 주기 검사 대상: 수집이 끝나지 않았거나 중지 설정이 남은 녹화. */
    List<Recording> findOpen();

    /** 시작 순서대로. */
    List<RecordingSegment> findSegments(long recordingId);

    RecordingSegment save(RecordingSegment segment);
}
