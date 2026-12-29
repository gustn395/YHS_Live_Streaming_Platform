package com.yhs.livestreaming.recording.out;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** FFmpeg 환경 확인(RC-T060, RC-D045 (4)). */
@ExtendWith(OutputCaptureExtension.class)
class FfmpegEnvironmentTest {

    private static final Path FFMPEG = Path.of("/opt/ffmpeg").toAbsolutePath();
    private static final Path FFPROBE = Path.of("/opt/ffprobe").toAbsolutePath();
    private static final String GOOD = "n8.1.3-1018-g945159fc5b-20261130";

    private final Map<Path, String> installed = new HashMap<>(Map.of(FFMPEG, "ffmpeg version " + GOOD + " Copyright",
            FFPROBE, "ffprobe version " + GOOD + " Copyright"));
    private long now;
    private int reads;

    private FfmpegEnvironment environment(Path ffmpeg, Path ffprobe) {
        return new FfmpegEnvironment(new FfmpegProperties(ffmpeg, ffprobe), path -> {
            reads++;
            return Optional.ofNullable(installed.get(path));
        }, () -> now);
    }

    @ParameterizedTest
    @ValueSource(strings = {GOOD, "8.1", "8.1.3", "n8.1.2", "8.1.2-full_build-www.gyan.dev"})
    void acceptsAnyPatchOf81(String version) {
        installed.put(FFMPEG, "ffmpeg version " + version + " Copyright (c) 2000-2026");
        assertThat(environment(FFMPEG, FFPROBE).isReady()).isTrue();
    }

    @ParameterizedTest
    @CsvSource({"8.0.1", "8.10", "8.11.1", "18.1", "7.1.3", "N-118000-g0123456", "9.0", "8", "8.1x"})
    void rejectsOtherVersions(String version) {
        installed.put(FFPROBE, "ffprobe version " + version + " Copyright");
        assertThat(environment(FFMPEG, FFPROBE).isReady()).isFalse();
    }

    @Test
    void rejectsSwappedPrograms() {
        assertThat(environment(FFPROBE, FFMPEG).isReady()).isFalse();
    }

    @Test
    void isNotReadyWithoutConfigurationOrProgram() {
        assertThat(environment(null, null).isReady()).isFalse();
        installed.remove(FFPROBE);
        assertThat(environment(FFMPEG, FFPROBE).isReady()).isFalse();
    }

    @Test
    void recoversWithinAMinuteWithoutRestartAndLogsOnlyChanges(CapturedOutput output) {
        installed.remove(FFMPEG);
        FfmpegEnvironment environment = environment(FFMPEG, FFPROBE);
        for (int minute = 0; minute < 5; minute++) {
            assertThat(environment.isReady()).isFalse();
            now += Duration.ofMinutes(1).toNanos();
        }
        assertThat(output.getAll().split("후처리를 멈춘다", -1)).hasSize(2);

        assertThat(environment.isReady()).isFalse();
        installed.put(FFMPEG, "ffmpeg version " + GOOD);
        now += Duration.ofSeconds(59).toNanos();
        assertThat(environment.isReady()).isFalse();
        now += Duration.ofSeconds(1).toNanos();
        assertThat(environment.isReady()).isTrue();

        installed.clear();
        now += Duration.ofMinutes(1).toNanos();
        assertThat(environment.isReady()).isFalse();
        assertThat(output.getAll().split("후처리를 멈춘다", -1)).hasSize(3);
    }

    @Test
    void doesNotRunProgramsOnEveryCall() {
        FfmpegEnvironment environment = environment(FFMPEG, FFPROBE);
        environment.isReady();
        environment.isReady();
        assertThat(reads).isEqualTo(2);
    }
}
