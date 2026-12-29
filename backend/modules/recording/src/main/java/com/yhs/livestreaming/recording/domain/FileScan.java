package com.yhs.livestreaming.recording.domain;

import java.util.List;

/**
 * 녹화 파일 하나를 검사한 결과(RC-D043).
 *
 * @param tracks 파일에 적힌 순서대로
 */
public record FileScan(Damage damage, List<TrackFormat> tracks, TrackScan video, TrackScan audio) {

    /**
     * 파일의 트랙 하나. 순서까지 같은 목록이어야 복사 병합할 수 있다(RC-D042 (3)·RC-D049).
     *
     * @param kind    영상도 음성도 아니면 null
     * @param details 병합하려면 같아야 하는 나머지. 영상 해상도는 섞여도 되므로 넣지 않는다
     */
    public record TrackFormat(MediaTrack kind, String codec, String details) {
    }

    public enum Damage {
        NONE,
        /** 마지막 조각만 덜 써졌다. 나머지 값은 온전한 부분까지의 것이다. */
        TAIL,
        /** 중간이 손상됐거나 손상된 범위를 확정할 수 없다. */
        BROKEN
    }

    /** 두 트랙 가운데 늦게 끝나는 쪽. */
    public long endMicros() {
        return Math.max(video.endMicros(), audio.endMicros());
    }
}
