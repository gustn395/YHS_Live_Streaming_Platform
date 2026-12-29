package com.yhs.livestreaming.recording.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.abort;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/** 실제 FFmpeg 확인(RC-T060). 로컬에 설정이 없으면 건너뛰고, CI에서는 없으면 실패한다. */
class FfmpegInstallationTest {

    static FfmpegProperties installed() {
        String ffmpeg = System.getenv("RECORDING_FFMPEG_PATH");
        String ffprobe = System.getenv("RECORDING_FFPROBE_PATH");
        if (ffmpeg == null || ffprobe == null) {
            assertThat(System.getenv("CI")).as("CI에는 RECORDING_FFMPEG_PATH와 RECORDING_FFPROBE_PATH가 있어야 한다")
                    .isNotEqualTo("true");
            abort("FFmpeg 경로가 설정되지 않았다");
        }
        return new FfmpegProperties(Path.of(ffmpeg), Path.of(ffprobe));
    }

    @Test
    void installedProgramsAreSupported() {
        assertThat(new FfmpegEnvironment(installed()).isReady()).isTrue();
    }
}
