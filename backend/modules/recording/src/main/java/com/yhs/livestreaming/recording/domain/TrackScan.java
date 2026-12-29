package com.yhs.livestreaming.recording.domain;

import java.util.List;

/**
 * 한 트랙의 모든 패킷을 훑어 남긴 값. 시각은 파일의 시작부터 센 마이크로초다.
 *
 * @param firstMicros     재생할 수 있는 첫 시각. 영상은 첫 키프레임이다
 * @param endMicros       마지막 패킷이 끝나는 시각
 * @param intervals       0.5초를 넘는 간격. 영상은 프레임 시각의 차이, 음성은 앞 패킷이 끝난 뒤의 빈 시간이다
 * @param shortLosses     0.5초 이하인 음성 공백. 영상은 원래 간격이 변하므로 비어 있다
 * @param unplacedMicros  너무 많아 위치를 적지 않은 짧은 음성 공백의 합
 * @param unplacedFrom    위치를 적지 않은 공백이 시작될 수 있는 가장 이른 시각
 */
public record TrackScan(long packets, long firstMicros, long endMicros, List<Interval> intervals,
                        List<Interval> shortLosses, long unplacedMicros, long unplacedFrom) {

    public static final TrackScan EMPTY = new TrackScan(0, 0, 0, List.of(), List.of(), 0, 0);

    public record Interval(long start, long end) {

        long length() {
            return end - start;
        }

        boolean overlaps(Interval other) {
            return start < other.end && other.start < end;
        }
    }

    public boolean isEmpty() {
        return packets == 0;
    }
}
