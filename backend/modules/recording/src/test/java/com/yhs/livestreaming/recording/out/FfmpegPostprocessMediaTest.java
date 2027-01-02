package com.yhs.livestreaming.recording.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import com.yhs.livestreaming.recording.app.Budget;
import com.yhs.livestreaming.recording.app.PostprocessException;
import com.yhs.livestreaming.recording.app.PostprocessException.Reason;
import com.yhs.livestreaming.recording.app.PostprocessMedia.Merged;
import com.yhs.livestreaming.recording.app.PostprocessMedia.Work;
import com.yhs.livestreaming.recording.app.ProcessJob;
import com.yhs.livestreaming.recording.domain.CloseEvidence;
import com.yhs.livestreaming.recording.domain.FileScan;
import com.yhs.livestreaming.recording.domain.FileScan.Damage;
import com.yhs.livestreaming.recording.domain.FileScan.TrackFormat;
import com.yhs.livestreaming.recording.domain.MediaTrack;
import com.yhs.livestreaming.recording.domain.RecordingFile;
import com.yhs.livestreaming.recording.domain.RecordingSegment;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * 실제 FFmpeg로 검사·병합·검증한다(RC-T013·RC-T014·RC-T017). 파일은 ffmpeg가 만든 1초 조각의 fMP4로, MediaMTX가 만드는 것과 구조가
 * 같다. 두 프로그램의 경로를 주지 않으면 건너뛰고 CI에서는 실패한다.
 */
class FfmpegPostprocessMediaTest {

    private static final String HEX = "0123456789abcdef0123456789abcdef";

    @TempDir
    static Path samples;
    @TempDir
    Path root;

    private final List<RecordingSegment> segments = new ArrayList<>();
    private final String token = UUID.randomUUID().toString();
    private FfmpegPostprocessMedia media;
    private Budget budget = new Budget(Duration.ofMinutes(2), System::nanoTime, () -> false);

    @BeforeAll
    static void makeSamples() throws Exception {
        FfmpegInstallationTest.installed();
        sample("wide.mp4", "640x360", 440, "-map", "0:a", "-map", "0:v");
        sample("small.mp4", "320x180", 880, "-map", "0:a", "-map", "0:v");
        sample("reversed.mp4", "640x360", 440, "-map", "0:v", "-map", "0:a");
        sample("silent.mp4", "640x360", 440, "-map", "0:v");
        sample("audio.mp4", "640x360", 440, "-map", "0:a");
    }

    /** 6초. 끝의 음성 채움을 피하려고 더 길게 만든 뒤 자른다. */
    private static void sample(String name, String size, int tone, String... maps) throws Exception {
        Path source = samples.resolve(name + ".mkv");
        ffmpeg("-f", "lavfi", "-i", "testsrc2=s=" + size + ":r=30:d=8", "-f", "lavfi", "-i",
                "sine=f=" + tone + ":r=48000:d=8", "-c:v", "libx264", "-profile:v", "baseline", "-pix_fmt", "yuv420p",
                "-g", "60", "-b:v", "600k", "-c:a", "libopus", source.toString());
        List<String> remux = new ArrayList<>(List.of("-i", source.toString(), "-t", "6"));
        remux.addAll(Arrays.asList(maps));
        remux.addAll(List.of("-c", "copy", "-movflags", "+empty_moov+default_base_moof", "-frag_duration", "1000000",
                samples.resolve(name).toString()));
        ffmpeg(remux.toArray(String[]::new));
    }

    private static void ffmpeg(String... arguments) throws Exception {
        List<String> command = new ArrayList<>(List.of(FfmpegInstallationTest.installed().ffmpegPath().toString(), "-nostdin", "-v",
                "error", "-y"));
        command.addAll(Arrays.asList(arguments));
        ProgramRunner.Result result = new ProgramRunner().run(command, samples, Duration.ofMinutes(1), line -> { },
                () -> false);
        assertThat(result.exitCode()).as(result.errorTail()).isZero();
    }

    @BeforeEach
    void setUp() {
        media = new FfmpegPostprocessMedia(FfmpegInstallationTest.installed(), root);
    }

    private Path input(String sample) throws IOException {
        int index = segments.size();
        RecordingFile file = RecordingFile.fromName(HEX, "2026-12-29_00-00-%02d-000000_Z.mp4".formatted(index * 6))
                .orElseThrow();
        Path path = root.resolve(file.relativePath());
        Files.createDirectories(path.getParent());
        Files.copy(samples.resolve(sample), path);
        RecordingSegment segment = RecordingSegment.open(1, file, false, false);
        ReflectionTestUtils.setField(segment, "id", index + 1L);
        segment.close(CloseEvidence.HOOK, Duration.ofSeconds(6), Files.size(path), Instant.EPOCH, Instant.EPOCH);
        segments.add(segment);
        return path;
    }

    private ProcessJob job() {
        return new ProcessJob(1, 1, HEX, token, segments, null, null);
    }

    /** 병합하는 동안에는 예상 크기와 프로세스가 기록돼 있어, 여기서 죽어도 다음 실행이 종료를 증명할 수 있다(RC-T076). */
    @Test
    void recordsTheMergeProcessWhileItRunsAndLeavesNothingBehind() throws Exception {
        input("wide.mp4");
        Path directory = root.resolve("processed/" + HEX);
        try (Work work = media.open(job(), budget)) {
            work.inspect(segments.get(0));
            work.merge(ids(), 1_234, written -> false);
            MergeRecord running = MergeRecord.read(directory, token).orElseThrow();
            assertThat(running.expectedBytes()).isEqualTo(1_234);
            assertThat(running.process()).satisfiesAnyOf(process -> assertThat(process).as("너무 빨리 끝났다").isNull(),
                    process -> assertThat(process.command()).contains("ffmpeg"));
        }
        assertThat(media.findLeftovers().orElseThrow().unproven()).isEmpty();
        try (Stream<Path> files = Files.list(directory)) {
            assertThat(files).isEmpty();
        }
    }

    private FileScan inspectOne() throws Exception {
        try (Work work = media.open(job(), budget)) {
            return work.inspect(segments.get(segments.size() - 1));
        }
    }

    private List<Long> ids() {
        return segments.stream().map(RecordingSegment::getId).toList();
    }

    private List<Path> filesUnder(String directory) throws IOException {
        Path path = root.resolve(directory);
        if (Files.notExists(path)) {
            return List.of();
        }
        try (Stream<Path> found = Files.walk(path)) {
            return found.filter(Files::isRegularFile).toList();
        }
    }

    @Test
    void mergesFilesWithDifferentResolutionsWithoutTouchingTheInputs() throws Exception {
        Path first = input("wide.mp4");
        Path second = input("small.mp4");
        byte[] before = Files.readAllBytes(first);

        try (Work work = media.open(job(), budget)) {
            for (RecordingSegment segment : segments) {
                FileScan scan = work.inspect(segment);
                assertThat(scan.damage()).isEqualTo(Damage.NONE);
                assertThat(scan.endMicros()).isCloseTo(6_000_000L, within(50_000L));
                assertThat(scan.tracks()).extracting(TrackFormat::kind)
                        .containsExactly(MediaTrack.AUDIO, MediaTrack.VIDEO);
            }
            work.merge(ids(), 1_000, written -> false);
            Merged merged = work.verify();
            assertThat(merged.offsets()).hasSize(2);
            assertThat(merged.offsets().get(0)).isCloseTo(0L, within(50_000L));
            assertThat(merged.offsets().get(1)).isCloseTo(6_000_000L, within(50_000L));
            assertThat(merged.durationMs()).isCloseTo(12_000L, within(50L));
            String path = work.publish();
            assertThat(path).isEqualTo("processed/" + HEX + "/" + token + ".mp4");
            assertThat(merged.sizeBytes()).isEqualTo(Files.size(root.resolve(path)));
            assertThat(merged.sha256()).as("업로드가 견줄 완성본의 해시(RC-D052 (4))").isEqualTo(HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(root.resolve(path)))));
            assertThat(merged.modifiedAt().truncatedTo(ChronoUnit.MICROS)).as("이름을 바꾼 뒤에도 같다").isEqualTo(
                    Files.getLastModifiedTime(root.resolve(path)).toInstant().truncatedTo(ChronoUnit.MICROS));
        }

        assertThat(filesUnder("processed")).as("임시 파일이 남지 않는다").hasSize(1);
        assertThat(filesUnder("")).hasSize(3);
        assertThat(Files.readAllBytes(first)).isEqualTo(before);
        assertThat(Files.readAllBytes(second)).isEqualTo(Files.readAllBytes(samples.resolve("small.mp4")));
        media.deleteResult(job());
        assertThat(filesUnder("processed")).isEmpty();
    }

    @Test
    void usesATruncatedFileUpToItsIntactPart() throws Exception {
        Path path = input("wide.mp4");
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.WRITE)) {
            channel.truncate(channel.size() - 30_000);
        }
        input("small.mp4");
        try (Work work = media.open(job(), budget)) {
            FileScan scan = work.inspect(segments.get(0));
            assertThat(scan.damage()).isEqualTo(Damage.TAIL);
            assertThat(scan.video().endMicros()).isBetween(4_900_000L, 5_990_000L);
            work.inspect(segments.get(1));
            work.merge(ids(), 1_000, written -> false);
            assertThat(work.verify().offsets()).hasSize(2);
        }
    }

    @Test
    void detectsDamageInsideTheFile() throws Exception {
        Path path = input("wide.mp4");
        try (RandomAccessFile file = new RandomAccessFile(path.toFile(), "rw")) {
            file.seek(file.length() - 20_000);
            byte[] noise = new byte[8_000];
            Arrays.fill(noise, (byte) 0xA5);
            file.write(noise);
        }
        FileScan scan = inspectOne();
        assertThat(scan.damage()).as("구조는 온전하고 끝 부분의 내용만 깨졌다").isEqualTo(Damage.NONE);
        assertThat(scan.videoDamage()).singleElement().satisfies(damage -> {
            assertThat(damage.start()).isBetween(4_500_000L, 6_000_000L);
            assertThat(damage.end()).isEqualTo(scan.video().endMicros());
        });
    }

    // ---- 디코딩 손상(RC-T094·RC-T096). wide.mp4는 30fps이고 키프레임은 0, 60, 120번이다 ----

    private record Sample(long millis, String hash) {
    }

    private static List<String> output(Path program, String... arguments) throws Exception {
        List<String> lines = new ArrayList<>();
        List<String> command = new ArrayList<>(List.of(program.toString()));
        command.addAll(Arrays.asList(arguments));
        new ProgramRunner().run(command, samples, Duration.ofMinutes(1), lines::add, () -> false);
        return lines;
    }

    /** 단일 스레드로 디코딩한 화면. 여러 스레드로 하면 손상 뒤의 화면이 실행마다 다를 수 있다. */
    private static List<Sample> frames(Path path) throws Exception {
        return output(FfmpegInstallationTest.installed().ffmpegPath(), "-nostdin", "-v", "error", "-copyts", "-threads", "1",
                "-i", path.toString(), "-map", "0:v", "-fps_mode", "passthrough", "-enc_time_base", "1:1000000", "-f",
                "framemd5", "-").stream().filter(line -> !line.startsWith("#")).map(line -> line.split(","))
                .map(line -> new Sample(Math.round(Long.parseLong(line[2].strip()) / 1_000.0), line[5].strip())).toList();
    }

    private static List<String[]> packets(Path path, String stream) throws Exception {
        return output(FfmpegInstallationTest.installed().ffprobePath(), "-v", "error", "-select_streams", stream,
                "-show_entries", "packet=pts_time,size,pos,data_hash", "-show_data_hash", "CRC32", "-of", "csv=p=0",
                path.toString()).stream().map(line -> line.split(",")).toList();
    }

    private static List<Sample> audio(Path path) throws Exception {
        return packets(path, "a").stream()
                .map(packet -> new Sample(Math.round(Double.parseDouble(packet[0]) * 1_000), packet[3])).toList();
    }

    /** 영상 패킷의 뒤쪽 절반을 0으로 채운다. */
    private static void damageVideo(Path path, int... numbers) throws Exception {
        List<String[]> packets = packets(path, "v");
        try (RandomAccessFile file = new RandomAccessFile(path.toFile(), "rw")) {
            for (int number : numbers) {
                int size = Integer.parseInt(packets.get(number)[1]);
                file.seek(Long.parseLong(packets.get(number)[2]) + size / 2);
                file.write(new byte[size - size / 2]);
            }
        }
    }

    /** Opus 패킷의 첫 바이트를 바꿔 디코더가 거절하게 한다. */
    private static void damageAudio(Path path, int... numbers) throws Exception {
        List<String[]> packets = packets(path, "a");
        try (RandomAccessFile file = new RandomAccessFile(path.toFile(), "rw")) {
            for (int number : numbers) {
                file.seek(Long.parseLong(packets.get(number)[2]));
                file.write(new byte[]{(byte) 0xFF, 0});
            }
        }
    }

    /** 검사하고 합쳐 검증까지 통과한 결과. */
    private Path merge() throws Exception {
        try (Work work = media.open(job(), budget)) {
            for (RecordingSegment segment : segments) {
                work.inspect(segment);
            }
            work.merge(ids(), 1_000, written -> false);
            work.verify();
            return root.resolve(work.publish());
        }
    }

    private static <T> List<T> without(List<T> all, int from, int to) {
        List<T> kept = new ArrayList<>(all.subList(0, from));
        kept.addAll(all.subList(to, all.size()));
        return kept;
    }

    /**
     * 남은 화면은 모두 원본과 같고, 정상 화면은 하나도 빠지지 않고, 시각이 그대로다.
     *
     * @param from 빠져야 하는 첫 번호
     * @param to   다시 나와야 하는 번호
     */
    @ParameterizedTest
    @CsvSource({"0, 0, 60", "60, 60, 120", "70, 70, 120", "119, 119, 120", "120, 120, 180", "179, 179, 180",
            "60:120, 60, 180", "70:75, 70, 120"})
    void removesOnlyTheDamagedVideo(String damaged, int from, int to) throws Exception {
        Path path = input("wide.mp4");
        List<Sample> original = frames(path);
        List<Sample> sound = audio(path);
        assertThat(original).hasSize(180);
        damageVideo(path, Arrays.stream(damaged.split(":")).mapToInt(Integer::parseInt).toArray());
        byte[] before = Files.readAllBytes(path);

        FileScan scan = inspectOne();
        assertThat(scan.damage()).isEqualTo(Damage.NONE);
        assertThat(scan.audioDamage()).isEmpty();
        assertThat(scan.videoDamage()).singleElement().satisfies(damage -> {
            assertThat(damage.start()).isCloseTo(original.get(from).millis() * 1_000, within(1_000L));
            assertThat(damage.end()).isCloseTo(to == 180 ? scan.video().endMicros() : original.get(to).millis() * 1_000,
                    within(1_000L));
        });
        Path result = merge();
        assertThat(frames(result)).isEqualTo(without(original, from, to));
        assertThat(audio(result)).isEqualTo(sound);
        assertThat(Files.readAllBytes(path)).as("원본은 그대로다").isEqualTo(before);
    }

    /** 프레임이 통째로 빠지면 오류가 없어도 다음 키프레임까지 화면이 깨진다. */
    @Test
    void removesTheVideoAfterAMissingFrame() throws Exception {
        Path path = input("wide.mp4");
        List<Sample> original = frames(path);
        ffmpeg("-i", samples.resolve("wide.mp4").toString(), "-map", "0", "-c", "copy", "-bsf:v", "noise=drop='eq(n,70)'",
                "-movflags", "+empty_moov+default_base_moof", "-frag_duration", "1000000", path.toString());
        assertThat(inspectOne().videoDamage()).singleElement().satisfies(damage -> {
            assertThat(damage.start()).as("마지막 정상 화면부터").isCloseTo(original.get(69).millis() * 1_000,
                    within(1_000L));
            assertThat(damage.end()).isCloseTo(original.get(120).millis() * 1_000, within(1_000L));
        });
        assertThat(frames(merge())).isEqualTo(without(original, 70, 120));
    }

    /** 해상도가 다른 두 파일의 경계에서도 뒤 파일의 시각이 당겨지지 않는다. */
    @Test
    void keepsTheTimeOfTheNextFile() throws Exception {
        List<Path> paths = List.of(input("wide.mp4"), input("small.mp4"));
        List<Sample> clean;
        List<Sample> sound;
        try (Work work = media.open(job(), budget)) {
            work.inspect(segments.get(0));
            work.inspect(segments.get(1));
            work.merge(ids(), 1_000, written -> false);
            Path part = root.resolve("processed/" + HEX + "/" + token + ".part");
            clean = frames(part);
            sound = audio(part);
        }
        assertThat(clean).hasSize(360);
        damageVideo(paths.get(0), 130);
        damageVideo(paths.get(1), 0);
        Path result = merge();
        assertThat(frames(result)).isEqualTo(without(clean, 130, 240));
        assertThat(audio(result)).isEqualTo(sound);
    }

    /** 한 파일 안에서 해상도가 바뀌는 키프레임(180번)의 앞과 그 키프레임이 깨져도 같다. */
    @ParameterizedTest
    @CsvSource({"170, 170, 180", "180, 180, 240", "200, 200, 240"})
    void removesTheDamageAroundAResolutionChange(int damaged, int from, int to) throws Exception {
        Path wide = input("wide.mp4");
        input("small.mp4");
        Path joined = merge();
        Files.delete(wide);
        segments.clear();
        Path path = input("wide.mp4");
        ffmpeg("-i", joined.toString(), "-map", "0", "-c", "copy", "-movflags", "+empty_moov+default_base_moof",
                "-frag_duration", "1000000", path.toString());
        Files.delete(joined);
        List<Sample> original = frames(path);
        List<Sample> sound = audio(path);
        assertThat(original).hasSize(360);
        damageVideo(path, damaged);

        FileScan scan = inspectOne();
        assertThat(scan.videoDamage()).singleElement().satisfies(damage -> {
            assertThat(damage.start()).isCloseTo(original.get(from).millis() * 1_000, within(1_000L));
            assertThat(damage.end()).isCloseTo(original.get(to).millis() * 1_000, within(1_000L));
        });
        Path result = merge();
        assertThat(frames(result)).isEqualTo(without(original, from, to));
        assertThat(audio(result)).isEqualTo(sound);
    }

    /** 한 줄로 이을 수 있는 수보다 많은 구간을 뺀다. 음수는 끝에서 센 번호다. */
    @ParameterizedTest
    @CsvSource({"0, 1", "10, 1", "-1, 1", "10, 120"})
    void removesOnlyTheDamagedAudio(int first, int count) throws Exception {
        Path path = input("wide.mp4");
        List<Sample> video = frames(path);
        List<Sample> sound = new ArrayList<>(audio(path));
        int[] numbers = IntStream.range(0, count)
                .map(i -> (first < 0 ? sound.size() + first : first) + i * 2).toArray();
        damageAudio(path, numbers);
        FileScan scan = inspectOne();
        assertThat(scan.audioDamage()).hasSize(count);
        assertThat(scan.videoDamage()).isEmpty();
        assertThat(scan.audioDamage().get(0).start()).isCloseTo(sound.get(numbers[0]).millis() * 1_000, within(1_000L));
        for (int i = count - 1; i >= 0; i--) {
            sound.remove(numbers[i]);
        }
        Path result = merge();
        assertThat(audio(result)).isEqualTo(sound);
        assertThat(frames(result)).isEqualTo(video);
    }

    /** 마지막 화면이 0.5초보다 길면 영상이 끝나는 시각을 모른다. 그 화면이 깨진 것까지 잊지는 않는다(RC-D089 (4)·(7)). */
    @ParameterizedTest
    @ValueSource(ints = {1, 3})
    void remembersDamageOfALongLastFrame(int count) throws Exception {
        Path path = input("wide.mp4");
        ffmpeg("-f", "lavfi", "-i", "testsrc2=s=640x360:r=1:d=" + count, "-c:v", "libx264", "-profile:v", "baseline",
                "-pix_fmt", "yuv420p", "-g", "1", "-movflags", "+empty_moov+default_base_moof+frag_keyframe", path.toString());
        damageVideo(path, count - 1);
        FileScan scan = inspectOne();
        assertThat(scan.video().packets()).isEqualTo(count);
        assertThat(scan.videoDamage()).as("%s", scan).hasSize(1);
        assertThat(scan.isVideoLost()).isEqualTo(count == 1);
    }

    /** 표시 순서가 바뀌는 영상에서는 프레임이 바로 나오지 않는다. 맨 앞의 재정렬이 시작되기 전 프레임은 로그가 없어 찾지 못한다(한계). */
    @ParameterizedTest
    @ValueSource(ints = {2, 30, 60})
    void findsDamageInReorderedVideo(int damaged) throws Exception {
        Path path = input("wide.mp4");
        ffmpeg("-f", "lavfi", "-i", "testsrc2=s=640x360:r=30:d=6", "-c:v", "libx264", "-profile:v", "main", "-bf", "2",
                "-pix_fmt", "yuv420p", "-g", "60", "-movflags", "+empty_moov+default_base_moof", "-frag_duration", "1000000",
                path.toString());
        assertThat(inspectOne().videoDamage()).isEmpty();
        damageVideo(path, damaged);
        assertThat(inspectOne().videoDamage()).hasSize(1);
    }

    /** 길이 값이 깨지면 FFmpeg가 병합하다가 그 패킷에서 멈춘다. 일부만 담긴 결과를 내지 않는다. */
    @Test
    void aKeyFrameWhoseLengthIsBrokenIsNeverPublished() throws Exception {
        Path path = input("wide.mp4");
        try (RandomAccessFile file = new RandomAccessFile(path.toFile(), "rw")) {
            file.seek(Long.parseLong(packets(path, "v").get(60)[2]));
            file.write(new byte[]{0x7F, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF});
        }
        assertThat(inspectOne().videoDamage()).hasSize(1);
        assertThatThrownBy(this::merge).isInstanceOf(PostprocessException.class);
    }

    /** 영상이 모두 깨지면 프레임이 하나도 나오지 않는다. 디코더가 내용의 오류를 알렸으므로 파일의 손상이다. */
    @Test
    void aFileWhoseVideoIsAllDamaged() throws Exception {
        Path path = input("wide.mp4");
        List<String[]> packets = packets(path, "v");
        try (RandomAccessFile file = new RandomAccessFile(path.toFile(), "rw")) {
            for (String[] packet : packets) {
                byte[] noise = new byte[Integer.parseInt(packet[1])];
                Arrays.fill(noise, (byte) 0xA5);
                file.seek(Long.parseLong(packet[2]));
                file.write(noise);
            }
        }
        FileScan scan = inspectOne();
        assertThat(scan.damage()).isEqualTo(Damage.NONE);
        assertThat(scan.isVideoLost()).as("%s", scan).isTrue();
        assertThat(scan.audioDamage()).isEmpty();
    }

    /** 프레임이 없다는 것과 종료 코드만으로는 손상이 아니다. 디코더가 내용의 오류를 알려야 한다(RC-T097). */
    @Test
    void onlyTheDecoderCanBlameTheFile() {
        String fault = "[h264 @ 0000018f] Invalid NAL unit size (-15 > 659).\n[vist#0:1/h264 @ 01] [dec:h264 @ 01] Error";
        assertThat(FfmpegPostprocessMedia.isMediaFault("h264", 0, fault)).isTrue();
        assertThat(FfmpegPostprocessMedia.isMediaFault("h264", 3, fault)).as("프레임이 나왔다").isFalse();
        assertThat(FfmpegPostprocessMedia.isMediaFault("h264", 0, "")).as("아무 말 없이 죽었다").isFalse();
        assertThat(FfmpegPostprocessMedia.isMediaFault("h264", 0, "[in#0 @ 01] Error opening input: Permission denied"))
                .isFalse();
        assertThat(FfmpegPostprocessMedia.isMediaFault("h264", 0, "[h264 @ 01] get_buffer() failed\nCannot allocate memory"))
                .isFalse();
    }

    /** 바깥 구조는 맞지만 트랙 설명이 망가져 열 수 없는 파일. 프로그램은 정상이므로 입력의 손상이다. */
    @Test
    void anUnreadableFileIsBroken() throws Exception {
        Path path = input("wide.mp4");
        byte[] bytes = Files.readAllBytes(path);
        int entryCount = new String(bytes, StandardCharsets.ISO_8859_1).indexOf("stsd") + 8;
        Files.write(path, ByteBuffer.wrap(bytes).putInt(entryCount, Integer.MAX_VALUE).array());
        assertThat(inspectOne().damage()).isEqualTo(Damage.BROKEN);
    }

    /** 프로그램이 없거나 잘못됐으면 파일의 손상으로 보지 않는다(RC-D045 (4)). */
    @Test
    void aBrokenProgramIsNotADamagedFile() throws Exception {
        input("wide.mp4");
        FfmpegProperties good = FfmpegInstallationTest.installed();
        for (Path wrong : List.of(root.resolve("missing.exe"), good.ffmpegPath())) {
            media = new FfmpegPostprocessMedia(new FfmpegProperties(good.ffmpegPath(), wrong), root);
            assertThatThrownBy(this::inspectOne).extracting("reason").isEqualTo(Reason.UNAVAILABLE);
        }
    }

    @Test
    void hidesPathsInTheErrorsItLogs() {
        assertThat(FfmpegPostprocessMedia.withoutPaths("live/" + HEX + "/a.mp4: Invalid data\r\n[mov] D:\\rec\\b.mp4 failed"))
                .isEqualTo("<경로> Invalid data [mov] <경로> failed");
        assertThat(FfmpegPostprocessMedia.withoutPaths("x".repeat(600))).hasSize(500);
    }

    @Test
    void readsFilesWithoutVideoOrAudioOrAnything() throws Exception {
        input("audio.mp4");
        assertThat(inspectOne().video().isEmpty()).isTrue();
        input("silent.mp4");
        FileScan silent = inspectOne();
        assertThat(silent.audio().isEmpty()).isTrue();
        assertThat(silent.damage()).isEqualTo(Damage.NONE);
        Files.write(input("audio.mp4"), new byte[0]);
        assertThat(inspectOne().endMicros()).isZero();
    }

    @Test
    void reportsTheTrackOrder() throws Exception {
        input("reversed.mp4");
        assertThat(inspectOne().tracks()).extracting(TrackFormat::kind)
                .containsExactly(MediaTrack.VIDEO, MediaTrack.AUDIO);
    }

    @Test
    void mergesVideoOnlyFiles() throws Exception {
        input("silent.mp4");
        input("silent.mp4");
        try (Work work = media.open(job(), budget)) {
            work.inspect(segments.get(0));
            work.inspect(segments.get(1));
            work.merge(ids(), 1_000, written -> false);
            assertThat(work.verify().durationMs()).isCloseTo(12_000L, within(50L));
        }
    }

    /**
     * 병합은 키프레임마다 코덱 설정을 덧붙여 크기를 늘린다. 늘어난 키프레임의 영상 내용이 바뀐 것도 찾아야 한다. 디코딩하는 지점(처음, 경계, 끝)이 아닌
     * 8초의 키프레임을 바꾼다.
     */
    @Test
    void detectsAChangeInsideAGrownKeyFrame() throws Exception {
        input("wide.mp4");
        input("wide.mp4");
        for (boolean parameters : new boolean[]{false, true}) {
            try (Work work = media.open(job(), budget)) {
                work.inspect(segments.get(0));
                work.inspect(segments.get(1));
                work.merge(ids(), 1_000, written -> false);
                Path part = root.resolve("processed/" + HEX + "/" + token + ".part");
                assertThat(work.verify().offsets()).as("바꾸기 전").hasSize(2);
                long[] frame = keyFrameAt(part, 8);
                // 덧붙은 SPS는 길이 4바이트 뒤에서 시작한다. 뒤쪽은 영상 데이터다
                long position = parameters ? frame[0] + 6 : frame[0] + frame[1] / 2;
                try (RandomAccessFile file = new RandomAccessFile(part.toFile(), "rw")) {
                    file.seek(position);
                    int value = file.read();
                    file.seek(position);
                    file.write(value ^ 0x01);
                }
                assertThatThrownBy(work::verify).as("설정을 바꿈: %s", parameters)
                        .isInstanceOf(PostprocessException.class).hasMessageContaining("키프레임");
            }
        }
    }

    /** @return 그 시각 이후 첫 키프레임의 위치와 크기 */
    private static long[] keyFrameAt(Path path, int second) throws Exception {
        List<String> lines = new ArrayList<>();
        new ProgramRunner().run(List.of(FfmpegInstallationTest.installed().ffprobePath().toString(), "-v", "error", "-f",
                "mp4", "-select_streams", "v", "-show_entries", "packet=pts_time,size,pos,flags", "-of", "csv=p=0",
                path.toString()), samples, Duration.ofMinutes(1), lines::add, () -> false);
        String[] found = lines.stream().map(line -> line.split(","))
                .filter(line -> line[3].startsWith("K") && Double.parseDouble(line[0]) >= second - 0.1).findFirst()
                .orElseThrow();
        return new long[]{Long.parseLong(found[2]), Long.parseLong(found[1])};
    }

    /** 입력 검사를 건너뛰고 순서가 다른 파일을 합치면 종료 코드는 0이지만 검증이 막는다. */
    @Test
    void verificationCatchesAMergeThatLostVideo() throws Exception {
        input("wide.mp4");
        input("reversed.mp4");
        try (Work work = media.open(job(), budget)) {
            work.inspect(segments.get(0));
            work.inspect(segments.get(1));
            assertThatThrownBy(() -> {
                work.merge(ids(), 1_000, written -> false);
                work.verify();
            }).isInstanceOf(PostprocessException.class).extracting("reason").isEqualTo(Reason.FAILED);
        }
        assertThat(filesUnder("processed")).isEmpty();
    }

    @Test
    void stopsForSpaceAndCleansUp() throws Exception {
        input("wide.mp4");
        try (Work work = media.open(job(), budget)) {
            work.inspect(segments.get(0));
            assertThatThrownBy(() -> work.merge(ids(), 1_000, written -> true)).isInstanceOf(PostprocessException.class)
                    .extracting("reason").isEqualTo(Reason.NO_SPACE);
        }
        assertThat(filesUnder("processed")).isEmpty();
        assertThat(filesUnder("")).hasSize(1);
    }

    @Test
    void stopsWhenTimeIsUpOrCancelled() throws Exception {
        input("wide.mp4");
        budget = new Budget(Duration.ZERO, System::nanoTime, () -> false);
        assertThatThrownBy(this::inspectOne).extracting("reason").isEqualTo(Reason.TIMED_OUT);
        budget = new Budget(Duration.ofMinutes(1), System::nanoTime, () -> true);
        assertThatThrownBy(this::inspectOne).extracting("reason").isEqualTo(Reason.CANCELLED);
        assertThat(filesUnder("processed")).isEmpty();
    }

    /** 다른 작업의 결과는 덮지도 지우지도 않는다. */
    @Test
    void leavesResultsOfOtherJobsAlone() throws Exception {
        input("wide.mp4");
        Path other = root.resolve("processed/" + HEX + "/" + UUID.randomUUID() + ".mp4");
        Files.createDirectories(other.getParent());
        Files.writeString(other, "x");
        inspectOne();
        media.deleteResult(job());
        assertThat(other).hasContent("x");
    }
}
