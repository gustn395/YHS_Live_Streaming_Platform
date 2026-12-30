package com.yhs.livestreaming.recording.app;

import java.time.Duration;

/** 재생에 쓰는 Storage(RC-D082). 업로드와 제한 시간이 달라 {@link ReplayStorage}와 나눈다. 여러 스레드가 함께 부른다. */
public interface PlaybackStorage {

    /** 설정이 모두 맞는지. 거짓이면 다른 메서드를 부르지 않는다. */
    boolean isConfigured();

    /**
     * 객체가 있는지 확인한다. 영상 내용을 내려받지 않는다. 답이 없어도 정한 시간 안에 끝나지만 이름 조회(DNS)는 취소할 수 없어 더
     * 걸릴 수 있다. 요청 스레드에서 바로 부르지 않고 {@link PlaybackCheck}를 거친다.
     *
     * @return Storage가 객체가 없다고 분명히 답했을 때만 거짓
     * @throws PlaybackStorageException 있는지 없는지 확인하지 못했다
     */
    boolean exists(String objectKey);

    /** 서명 URL을 만든다. Storage에 요청하지 않는다. */
    PlaybackUrl sign(String objectKey, Duration validFor);
}
