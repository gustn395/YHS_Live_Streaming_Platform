package com.yhs.livestreaming.recording.app;

/** MediaMTX Control API로 한 방송의 녹화만 멈추고 되돌린다(RC-D025). 같은 호출을 반복해도 결과가 같다. */
public interface RecordingMediaControl {

    MediaPath findPath(String streamPathId);

    /**
     * {@link MediaClock}에 새 측정값을 넣으려고 가벼운 조회를 한 번 한다. 다른 호출의 응답도 같은 값을 넣는다.
     *
     * @return 통신에 성공했는지. 성공해도 쓸 수 있는 측정값이 아닐 수 있다
     */
    boolean sampleClock();

    /** 그 경로에 녹화 중지 설정이 있게 한다. 이미 있으면 그대로 두고, 다른 명시적 설정이 있으면 덮어쓰지 않는다. */
    ControlResult ensureStopped(String streamPathId);

    /** 우리가 만든 중지 설정만 지운다. 이미 없으면 DONE이다. */
    ControlResult removeStop(String streamPathId);
}
