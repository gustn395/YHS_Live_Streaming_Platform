package com.yhs.livestreaming.recording.app;

import java.time.Instant;

/**
 * MediaMTX가 알려 준 송출 경로의 현재 상태(RC-D032).
 *
 * @param connectionId 송출 연결 식별자. PUBLISHING일 때만 있다
 * @param availableAt  그 연결의 송출이 시작된 시각(MediaMTX 시계). PUBLISHING일 때만 있다
 * @param codec        영상 코덱 판정
 */
public record MediaPath(State state, String connectionId, Instant availableAt, VideoCodec codec) {

    public enum State {
        PUBLISHING,
        /** 응답으로 송출이 없음을 확인했다. */
        IDLE,
        /** 응답은 받았지만 판정할 수 없다. */
        UNKNOWN,
        /** 연결 실패·Timeout·5xx. */
        UNAVAILABLE
    }

    public enum VideoCodec {
        H264,
        /** 녹화를 지원하지 않는 영상 코덱(RC-D032 (2)). */
        UNSUPPORTED,
        /** 트랙이 아직 없거나 영상 트랙을 알아볼 수 없다. */
        UNDETERMINED
    }

    public static MediaPath publishing(String connectionId, Instant availableAt, VideoCodec codec) {
        return new MediaPath(State.PUBLISHING, connectionId, availableAt, codec);
    }

    public static MediaPath of(State state) {
        return new MediaPath(state, null, null, VideoCodec.UNDETERMINED);
    }

    public boolean isSameConnection(MediaPath other) {
        return state == State.PUBLISHING && other.state == State.PUBLISHING && connectionId.equals(other.connectionId)
                && availableAt.equals(other.availableAt);
    }
}
