package com.yhs.livestreaming.recording.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class FfmpegPropertiesTest {

    /** 상대 경로나 이름만 받으면 PATH의 검증하지 않은 버전이 실행될 수 있다. */
    @Test
    void acceptsOnlyAbsolutePaths() {
        Path good = Path.of("/opt/ffmpeg").toAbsolutePath();
        assertThatThrownBy(() -> new FfmpegProperties(Path.of("ffmpeg"), good))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("ffmpeg-path");
        assertThatThrownBy(() -> new FfmpegProperties(good, Path.of("bin/ffprobe")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("ffprobe-path");
    }

    @Test
    void blankMeansNotInstalled() {
        assertThat(new FfmpegProperties(Path.of(""), null)).isEqualTo(new FfmpegProperties(null, null));
    }
}
