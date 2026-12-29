package com.yhs.livestreaming.recording.app;

import java.util.Optional;

/** MediaMTX Control API로 한 방송의 녹화만 멈추고 되돌린다(RC-D025). 같은 호출을 반복해도 결과가 같다. */
public interface RecordingMediaControl {

    MediaPath findPath(String streamPathId);

    /** 송출 중인 모든 경로. 조회에 실패했거나 빠진 경로가 있을 수 있으면 비어 있다. */
    Optional<PathListing> listPaths();

    /**
     * {@link MediaClock}에 새 측정값을 넣으려고 가벼운 조회를 한 번 한다. 다른 호출의 응답도 같은 값을 넣는다.
     *
     * @return 통신에 성공했는지. 성공해도 쓸 수 있는 측정값이 아닐 수 있다
     */
    boolean sampleClock();

    /** 그 경로에 녹화 중지 설정이 있게 한다. 이미 있으면 그대로 두고, 다른 명시적 설정이 있으면 덮어쓰지 않는다. */
    ControlResult ensureStopped(String streamPathId);

    /**
     * 아직 멈춘 적 없는 경로를 멈춘다. {@link #ensureStopped}와 결과는 같고, 설정을 더하는 요청부터 보내 보통 요청 하나로 끝난다.
     * 여러 스레드가 서로 다른 경로로 함께 불러도 된다.
     */
    ControlResult addStop(String streamPathId);

    /** 녹화 중지 설정이 실제로 있는지. 아무것도 바꾸지 않는다. 확인하지 못하면 false다. */
    boolean hasStop(String streamPathId);

    /** 우리가 만든 중지 설정만 지운다. 이미 없으면 DONE이다. */
    ControlResult removeStop(String streamPathId);
}
