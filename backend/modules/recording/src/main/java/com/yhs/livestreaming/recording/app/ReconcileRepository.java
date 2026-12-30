package com.yhs.livestreaming.recording.app;

import java.time.Instant;

/** 대사가 찾은 것의 기록(RC-D058·RC-D063). 녹화 상태를 바꾸지 않는다. */
public interface ReconcileRepository {

    /** 끝난 방송의 녹화를 만들지 못한 이유. */
    enum Reason {
        /** 폴더를 정상으로 읽었는데 파일이 없다. 녹화 폴더 설정이 틀려도 이렇게 보인다. */
        NO_FILE,
        UNREADABLE
    }

    /** 방송마다 한 행에 횟수와 마지막 확인 시각을 더한다. 해결된 적이 있으면 다시 미해결이 된다. */
    void recordMissing(long broadcastId, Reason reason, Instant now);

    /** 녹화가 생긴 방송을 해결로 바꾼다. @return 이번에 해결된 수 */
    int resolveRecorded(Instant now);

    /** 방송을 찾을 수 없는 폴더의 현재 개수와 용량. */
    void recordUnmatched(String streamPathId, int files, long bytes, Instant now);
}
