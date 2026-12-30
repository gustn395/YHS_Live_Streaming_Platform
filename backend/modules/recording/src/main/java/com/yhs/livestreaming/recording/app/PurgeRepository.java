package com.yhs.livestreaming.recording.app;

import java.time.Instant;
import java.util.List;
import java.util.Set;

/**
 * 삭제되거나 만료된 녹화의 물리 정리 저장소(RC-D071~RC-D073). {@code expiredBefore}는 방송 종료 시각이 이 시각이거나 앞서면 만료라는 뜻이다.
 */
public interface PurgeRepository {

    /** 아직 지우지 않았고 정리도 끝나지 않은 녹화. */
    record Unpurged(long recordingId, long broadcastId, Instant broadcastEndedAt) {
    }

    /** 로컬 파일을 지울 차례인 녹화. 오래 기다린 것부터다. */
    List<PurgeTarget> findLocalTargets(Instant now, Instant expiredBefore);

    /** 지울 객체가 있거나, 로컬 파일까지 지워 마무리만 남은 녹화. 오래 기다린 것부터다. */
    List<PurgeTarget> findObjectTargets(Instant now, Instant expiredBefore);

    /** 장부에 없을 때만 적는다. 이미 있으면 바꾸지 않는다. */
    void adoptObject(String objectKey, long recordingId, Instant now);

    /** 장부에 있고 지운 것을 확인하지 못한 객체. */
    Set<String> findRemainingObjects(long recordingId);

    /** 녹화 행과 객체 장부만 남기고 지운다. */
    void deleteDetails(long recordingId);

    /** ID가 {@code afterId}보다 큰 것을 ID 순서로. */
    List<Unpurged> findUnpurged(long afterId, int limit);
}
