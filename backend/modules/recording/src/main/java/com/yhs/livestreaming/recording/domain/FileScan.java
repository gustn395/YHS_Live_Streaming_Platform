package com.yhs.livestreaming.recording.domain;

import com.yhs.livestreaming.recording.domain.TrackScan.Interval;
import java.util.List;

/**
 * 녹화 파일 하나를 검사한 결과(RC-D043).
 *
 * @param tracks      파일에 적힌 순서대로
 * @param videoDamage 제대로 디코딩되지 않아 결과에서 뺄 영상의 시간(RC-D088). 순서대로이고 겹치지 않는다. video는 빼기 전의 값이다
 * @param audioDamage 음성의 같은 시간
 */
public record FileScan(Damage damage, List<TrackFormat> tracks, TrackScan video, TrackScan audio,
                       List<Interval> videoDamage, List<Interval> audioDamage) {

    public FileScan(Damage damage, List<TrackFormat> tracks, TrackScan video, TrackScan audio) {
        this(damage, tracks, video, audio, List.of(), List.of());
    }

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
        /** 열거나 끝까지 읽을 수 없거나 바깥 구조가 손상됐다. 읽을 수 있는 파일의 디코딩 손상은 videoDamage와 audioDamage에 둔다. */
        BROKEN
    }

    List<Interval> damageOf(MediaTrack track) {
        return track == MediaTrack.VIDEO ? videoDamage : audioDamage;
    }

    /** 손상에 닿은 영상 간격은 정지 화면이라고 볼 수 없다(RC-D047 (2)). */
    boolean touchesVideoDamage(Interval interval) {
        return videoDamage.stream()
                .anyMatch(damage -> damage.start() <= interval.end() && interval.start() <= damage.end());
    }

    /** 영상이 있지만 처음부터 끝까지 손상됐는지. 이런 파일은 병합에서 뺀다(RC-D089 (3)). */
    public boolean isVideoLost() {
        return !video.isEmpty() && videoDamage.size() == 1 && videoDamage.get(0).start() <= video.firstMicros()
                && videoDamage.get(0).end() >= video.endMicros();
    }

    /** 영상이 마지막까지 손상됐는지. 마지막 화면의 길이를 모르면 손상의 길이가 0일 수 있다. */
    boolean endsDamaged() {
        return !videoDamage.isEmpty() && videoDamage.get(videoDamage.size() - 1).end() >= video.endMicros();
    }

    /** 두 트랙 가운데 늦게 끝나는 쪽. */
    public long endMicros() {
        return Math.max(video.endMicros(), audio.endMicros());
    }
}
