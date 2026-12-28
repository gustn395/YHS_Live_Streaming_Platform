package com.yhs.livestreaming.recording.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** 녹화 파일 이름 해석과 경로 검증(RC-D015 (2)(3), RC-D023 (3), RC-D027). RC-T004·RC-T008의 형식 검사 몫이다. */
class RecordingFileTest {

    private static final String HEX = "0123456789abcdef0123456789abcdef";
    private static final String NAME = "2026-12-27_09-30-41-464985_Z.mp4";

    @Test
    void readsStartTimeFromFileName() {
        RecordingFile file = RecordingFile.fromHook("live/" + HEX, "/recordings/live/" + HEX + "/" + NAME).orElseThrow();

        assertThat(file.streamPathId()).isEqualTo(HEX);
        assertThat(file.relativePath()).isEqualTo("live/" + HEX + "/" + NAME);
        // 정렬은 마이크로초, 저장하는 시작 시각은 ms다(RC-D027 (4))
        assertThat(file.startOrder()).isEqualTo(1_798_363_841_464_985L);
        assertThat(file.startedAt()).isEqualTo(Instant.parse("2026-12-27T09:30:41.464Z"));
        assertThat(RecordingFile.fromName(HEX, NAME)).contains(file);
    }

    @Test
    void ordersFilesThatShareTheSameMillisecond() {
        RecordingFile first = RecordingFile.fromName(HEX, "2026-12-27_09-30-41-464001_Z.mp4").orElseThrow();
        RecordingFile second = RecordingFile.fromName(HEX, "2026-12-27_09-30-41-464002_Z.mp4").orElseThrow();

        assertThat(first.startedAt()).isEqualTo(second.startedAt());
        assertThat(first.startOrder()).isLessThan(second.startOrder());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/recordings/live/" + HEX + "/../" + HEX + "/" + NAME,
            "/recordings/../recordings/live/" + HEX + "/" + NAME,
            "/etc/passwd",
            "/recordings/live/" + HEX + "/",
            "/recordings/live/" + HEX + "/sub/" + NAME,
            "/recordings/live/" + HEX + "/-i.mp4",
            "/recordings/live/" + HEX + "/2026-12-27_09-30-41-464985_Z.mp4.sh",
            "/recordings/live/" + HEX + "/2026-12-27_09-30-41-464985_+0900.mp4",
            "/recordings/live/" + HEX + "/2026-02-30_09-30-41-464985_Z.mp4",
            "/recordings/live/" + HEX + "/2026-12-27_25-30-41-464985_Z.mp4",
            "/recordings/live/ffffffffffffffffffffffffffffffff/" + NAME,
            "recordings/live/" + HEX + "/" + NAME,
            "/recordings/live/" + HEX + "\\" + NAME,
            "/recordings/live/" + HEX + "/" + NAME + "\n",
            ""})
    void rejectsPathsOutsideTheExpectedShape(String path) {
        assertThat(RecordingFile.fromHook("live/" + HEX, path)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"live/0123456789ABCDEF0123456789ABCDEF", "live/abc", "other/" + HEX, HEX, ""})
    void rejectsMediaPathsThatAreNotBroadcastPaths(String mediaPath) {
        assertThat(RecordingFile.fromHook(mediaPath, "/recordings/" + mediaPath + "/" + NAME)).isEmpty();
    }

    @Test
    void rejectsMissingValues() {
        assertThat(RecordingFile.fromHook(null, "/recordings/live/" + HEX + "/" + NAME)).isEmpty();
        assertThat(RecordingFile.fromHook("live/" + HEX, null)).isEmpty();
        assertThat(RecordingFile.fromName(HEX, null)).isEmpty();
    }
}
