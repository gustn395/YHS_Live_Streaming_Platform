package com.yhs.livestreaming.recording.out;

import java.nio.file.Path;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * FFmpeg 위치(RC-D045 (4)). 없으면 기동은 되고 후처리만 멈춘다. PATH에서 찾으면 검증하지 않은 다른 버전이 실행될 수 있어 절대 경로만 받는다.
 *
 * @param ffmpegPath  ffmpeg 실행 파일({@code RECORDING_FFMPEG_PATH})
 * @param ffprobePath ffprobe 실행 파일({@code RECORDING_FFPROBE_PATH})
 */
@ConfigurationProperties("recording.postprocess")
record FfmpegProperties(Path ffmpegPath, Path ffprobePath) {

    FfmpegProperties {
        ffmpegPath = absolute(ffmpegPath, "recording.postprocess.ffmpeg-path");
        ffprobePath = absolute(ffprobePath, "recording.postprocess.ffprobe-path");
    }

    private static Path absolute(Path path, String name) {
        if (path == null || path.toString().isBlank()) {
            return null;
        }
        if (!path.isAbsolute()) {
            throw new IllegalArgumentException(name + "는 절대 경로여야 한다");
        }
        return path;
    }
}
