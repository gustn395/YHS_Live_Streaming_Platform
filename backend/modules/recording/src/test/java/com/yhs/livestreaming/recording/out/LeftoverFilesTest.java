package com.yhs.livestreaming.recording.out;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.recording.app.PostprocessMedia.Leftovers;
import com.yhs.livestreaming.recording.app.PostprocessMedia.UnprovenMerge;
import com.yhs.livestreaming.recording.out.ProcessProbe.Identity;
import com.yhs.livestreaming.recording.out.ProcessProbe.Seen;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 이전 실행이 남긴 후처리 파일의 정리(RC-T074·RC-T076). 실제 폴더를 쓴다. */
class LeftoverFilesTest {

    private static final String HEX = "0123456789abcdef0123456789abcdef";
    private static final String TOKEN = "11111111-2222-3333-4444-555555555555";
    private static final Identity MERGE = new Identity(100, Instant.EPOCH, "ffmpeg", "scope");

    @TempDir
    Path root;

    private final List<Seen> processes = new ArrayList<>(List.of(new Seen(1, Optional.empty(), Optional.empty())));
    private long now;
    private LeftoverFiles leftovers;

    private void start() {
        leftovers = new LeftoverFiles(root, new ProcessProbe(() -> processes, () -> Optional.of("scope"), 1),
                () -> now);
    }

    private Path write(String relative, int size) throws IOException {
        Path path = root.resolve(relative);
        Files.createDirectories(path.getParent());
        return Files.write(path, new byte[size]);
    }

    private Path temporary(String suffix, int size) throws IOException {
        return write("processed/" + HEX + "/" + TOKEN + suffix, size);
    }

    private Leftovers sweepAfter(Duration duration) {
        now += duration.toNanos();
        return leftovers.sweep().orElseThrow();
    }

    @Test
    void deletesTheFilesOfAnEndedMergeOnlyAfterThirtyQuietSeconds() throws Exception {
        start();
        Path part = temporary(".part", 10);
        Path log = temporary(".video.log", 5);
        Path videoDrop = temporary(".video.drop", 4);
        Path audioDrop = temporary(".audio.drop", 4);
        Path list = write("postprocess-" + TOKEN + ".txt", 3);
        MergeRecord.write(part.getParent(), TOKEN, 1_000, MERGE);

        assertThat(sweepAfter(Duration.ZERO).unproven()).isEmpty();
        assertThat(part).exists();
        assertThat(sweepAfter(Duration.ofSeconds(29)).pending()).isTrue();
        Files.write(part, new byte[11]);
        assertThat(sweepAfter(Duration.ofSeconds(2)).pending()).as("그 사이 커졌다").isTrue();
        assertThat(part).exists();

        Leftovers done = sweepAfter(Duration.ofSeconds(30));

        assertThat(done.pending()).isFalse();
        assertThat(List.of(part, log, videoDrop, audioDrop, list, MergeRecord.pathOf(part.getParent(), TOKEN)))
                .allSatisfy(path -> assertThat(path).doesNotExist());
    }

    @Test
    void keepsEverythingWhileTheEndIsNotProven() throws Exception {
        start();
        processes.add(new Seen(100, Optional.empty(), Optional.empty()));
        Path part = temporary(".part", 400);
        Path log = temporary(".video.log", 5);
        MergeRecord.write(part.getParent(), TOKEN, 1_000, MERGE);

        sweepAfter(Duration.ZERO);
        Leftovers left = sweepAfter(Duration.ofDays(9));

        assertThat(left.unproven()).containsExactly(new UnprovenMerge(HEX, TOKEN, 1_000L, 400L));
        assertThat(part).exists();
        assertThat(log).exists();
    }

    /** 병합을 시작하기 직전에 죽었거나, 기록이 없던 이전 버전이 남겼거나, 기록을 읽을 수 없다. */
    @Test
    void aMergeWithoutAReadableProcessRecordIsNeverProven() throws Exception {
        start();
        Path part = temporary(".part", 400);
        sweepAfter(Duration.ZERO);
        assertThat(sweepAfter(Duration.ofDays(9)).unproven())
                .containsExactly(new UnprovenMerge(HEX, TOKEN, null, 400L));

        MergeRecord.write(part.getParent(), TOKEN, 1_000, null);
        assertThat(sweepAfter(Duration.ofDays(9)).unproven())
                .containsExactly(new UnprovenMerge(HEX, TOKEN, 1_000L, 400L));

        Files.writeString(MergeRecord.pathOf(part.getParent(), TOKEN), "pid=x\nexpected=");
        assertThat(sweepAfter(Duration.ofDays(9)).unproven())
                .containsExactly(new UnprovenMerge(HEX, TOKEN, null, 400L));
        assertThat(part).exists();
    }

    /** 결과 파일이 아직 없으면 이미 쓴 양을 모른다. */
    @Test
    void anUnwrittenResultLeavesTheWrittenSizeUnknown() throws Exception {
        start();
        Path directory = Files.createDirectories(root.resolve("processed/" + HEX));
        MergeRecord.write(directory, TOKEN, 1_000, null);
        assertThat(sweepAfter(Duration.ZERO).unproven())
                .containsExactly(new UnprovenMerge(HEX, TOKEN, 1_000L, null));
    }

    /** 병합을 시작한 적이 없으면 파일을 쓴 것은 이미 끝난 Backend다. */
    @Test
    void deletesScanLogsOfAJobThatNeverMerged() throws Exception {
        start();
        Path log = temporary(".audio.log", 5);
        assertThat(sweepAfter(Duration.ZERO).unproven()).isEmpty();
        sweepAfter(Duration.ofSeconds(30));
        assertThat(log).doesNotExist();
    }

    @Test
    void reportsResultsWithoutDeletingThem() throws Exception {
        start();
        Path result = temporary(".mp4", 5);
        write("processed/" + HEX + "/notes.txt", 1);
        write("processed/other/" + TOKEN + ".mp4", 1);
        sweepAfter(Duration.ZERO);

        assertThat(sweepAfter(Duration.ofDays(9)).results())
                .containsExactly("processed/" + HEX + "/" + TOKEN + ".mp4");
        assertThat(result).exists();
    }

    @Test
    void anUnreadableRootIsNotAnEmptyOne() {
        root = root.resolve("none");
        start();
        assertThat(leftovers.sweep()).isEmpty();
    }

    @Test
    void aRootWithoutResultsHasNoLeftovers() {
        start();
        assertThat(sweepAfter(Duration.ZERO)).isEqualTo(new Leftovers(List.of(), List.of(), false));
    }
}
