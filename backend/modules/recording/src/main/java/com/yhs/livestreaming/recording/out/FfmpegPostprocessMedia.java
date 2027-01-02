package com.yhs.livestreaming.recording.out;

import com.yhs.livestreaming.recording.app.Budget;
import com.yhs.livestreaming.recording.app.PostprocessException;
import com.yhs.livestreaming.recording.app.PostprocessException.Reason;
import com.yhs.livestreaming.recording.app.PostprocessMedia;
import com.yhs.livestreaming.recording.app.ProcessJob;
import com.yhs.livestreaming.recording.app.RecordingProperties;
import com.yhs.livestreaming.recording.domain.FileScan;
import com.yhs.livestreaming.recording.domain.FileScan.Damage;
import com.yhs.livestreaming.recording.domain.FileScan.TrackFormat;
import com.yhs.livestreaming.recording.domain.MediaTrack;
import com.yhs.livestreaming.recording.domain.RecordingSegment;
import com.yhs.livestreaming.recording.domain.TrackScan;
import com.yhs.livestreaming.recording.domain.TrackScan.Interval;
import com.yhs.livestreaming.recording.domain.TrackScanner;
import com.yhs.livestreaming.recording.out.DamageScanner.AnalysisException;
import com.yhs.livestreaming.recording.out.DamageScanner.Range;
import com.yhs.livestreaming.recording.out.MergeComparison.MergeRejectedException;
import com.yhs.livestreaming.recording.out.PacketLog.Packet;
import com.yhs.livestreaming.recording.out.ProgramRunner.Ending;
import com.yhs.livestreaming.recording.out.ProgramRunner.Result;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongPredicate;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * FFmpeg로 하는 검사·병합·검증(RC-D021·RC-D043). 결과는 {@code processed/<경로 식별자>/<토큰>.mp4}이고, 만드는 동안의 파일도 모두 토큰이 들어 있어
 * 다른 작업의 것과 섞이지 않는다. 강제로 죽어 남은 파일은 {@link LeftoverFiles}가 정리한다.
 *
 * <p>프로그램의 작업 폴더를 녹화 루트로 두고, 형식을 확인한 상대 경로만 인자로 준다. 네트워크 등 다른 입력 방식은 막는다.
 */
@Component
public class FfmpegPostprocessMedia implements PostprocessMedia {

    private static final Logger log = LoggerFactory.getLogger(FfmpegPostprocessMedia.class);
    static final String DIRECTORY = "processed";
    private static final long DECODE_MICROS = 3_000_000;
    private static final long WATCH_NANOS = 1_000_000_000L;
    private static final String PACKET_ENTRIES = "packet=stream_index,pts_time,duration_time,size,flags,data_hash";
    private static final List<String> INPUT = List.of("-protocol_whitelist", "file", "-f", "mp4");

    private final FfmpegProperties programs;
    private final FfmpegEnvironment environment;
    private final Path configuredRoot;
    private final ProgramRunner runner = new ProgramRunner();
    private final ProcessProbe probe = new ProcessProbe();
    private final LeftoverFiles leftovers;

    @Autowired
    FfmpegPostprocessMedia(FfmpegProperties programs, FfmpegEnvironment environment, RecordingProperties properties) {
        this(programs, environment, properties.root());
    }

    FfmpegPostprocessMedia(FfmpegProperties programs, Path root) {
        this(programs, new FfmpegEnvironment(programs), root);
    }

    private FfmpegPostprocessMedia(FfmpegProperties programs, FfmpegEnvironment environment, Path root) {
        this.programs = programs;
        this.environment = environment;
        this.configuredRoot = root;
        this.leftovers = root == null ? null : new LeftoverFiles(root, probe, System::nanoTime);
    }

    @Override
    public boolean isReady() {
        return configuredRoot != null && environment.isReady();
    }

    @Override
    public Work open(ProcessJob job, Budget budget) throws PostprocessException {
        try {
            Path root = configuredRoot.toRealPath();
            Path directory = root.resolve(directoryOf(job));
            Files.createDirectories(directory);
            if (!directory.toRealPath().equals(directory)) {
                throw new IOException("결과 폴더가 녹화 루트 안의 실제 폴더가 아니다");
            }
            return new FfmpegWork(job, budget, root, directory);
        } catch (IOException ex) {
            throw failed("작업 폴더를 준비하지 못했다", ex);
        }
    }

    @Override
    public Optional<Leftovers> findLeftovers() {
        return leftovers == null ? Optional.empty() : leftovers.sweep();
    }

    @Override
    public void deleteResult(ProcessJob job) {
        try {
            Path root = configuredRoot.toRealPath();
            Path directory = root.resolve(directoryOf(job));
            if (directory.toRealPath().equals(directory)) {
                Files.deleteIfExists(directory.resolve(job.token() + ".mp4"));
            }
        } catch (NoSuchFileException ex) {
            // 지울 것이 없다
        } catch (IOException ex) {
            log.warn("쓰지 않는 결과 파일을 지우지 못했다: recordingId={}, type={}", job.recordingId(),
                    ex.getClass().getName());
        }
    }

    private static String directoryOf(ProcessJob job) {
        return DIRECTORY + "/" + job.streamPathId();
    }

    private static PostprocessException failed(String message, Exception cause) {
        return new PostprocessException(Reason.FAILED, message, cause);
    }

    /** ffprobe가 {@code 이름=값}으로 적은 한 줄. */
    private static Map<String, String> fieldsOf(String line) {
        Map<String, String> fields = new HashMap<>();
        for (String field : line.split("\\|")) {
            int equals = field.indexOf('=');
            if (equals > 0) {
                fields.put(field.substring(0, equals), field.substring(equals + 1));
            }
        }
        return fields;
    }

    private static Long microsOf(String seconds) {
        try {
            return seconds == null || seconds.equals("N/A") ? null
                    : new BigDecimal(seconds).movePointRight(6).longValue();
        } catch (NumberFormatException ex) {
            throw new AnalysisException("시각을 해석하지 못했다");
        }
    }

    private interface PacketConsumer {
        void accept(MediaTrack track, Packet packet, long duration) throws IOException;
    }

    /** 그 번호의 패킷을 빼는 bitstream filter. 구간은 하나 이상이다. */
    static String dropFilter(List<long[]> ranges) {
        return "noise=drop='" + anyOf(ranges) + "'";
    }

    /** FFmpeg는 항을 100개 넘게 이어 더한 식을 거부한다. 반씩 묶으면 수천 개도 된다. */
    private static String anyOf(List<long[]> ranges) {
        if (ranges.size() == 1) {
            return "between(n," + ranges.get(0)[0] + "," + (ranges.get(0)[1] - 1) + ")";
        }
        int half = ranges.size() / 2;
        return "(" + anyOf(ranges.subList(0, half)) + "+" + anyOf(ranges.subList(half, ranges.size())) + ")";
    }

    /** 디코더가 내용의 오류를 알렸는지. 프레임이 나왔거나, 자원이 부족했거나, 디코더가 알린 것이 없으면 파일의 손상으로 보지 않는다. */
    static boolean isMediaFault(String codec, long frames, String errors) {
        return frames == 0 && errors.contains("[" + codec + " @ ") && !errors.contains("Cannot allocate memory")
                && !errors.contains("Resource temporarily unavailable");
    }

    /** 로그 한 줄에 넣을 수 있게 경로를 가리고 끝의 500자만 남긴다. */
    static String withoutPaths(String errors) {
        String line = errors.replaceAll("\\S*[/\\\\]\\S*", "<경로>").replaceAll("\\s+", " ");
        return line.substring(Math.max(0, line.length() - 500));
    }

    private final class FfmpegWork implements Work {

        private final ProcessJob job;
        private final Budget budget;
        private final Path root;
        private final Path directory;
        private final Path part;
        private final Path list;
        private final String partName;
        private final PacketLog packets;
        private final Map<Long, FileScan> scans = new HashMap<>();
        private List<Long> merged = List.of();
        private ProcessHandle merging;

        FfmpegWork(ProcessJob job, Budget budget, Path root, Path directory) throws IOException {
            this.job = job;
            this.budget = budget;
            this.root = root;
            this.directory = directory;
            this.partName = directoryOf(job) + "/" + job.token() + ".part";
            this.part = root.resolve(partName);
            // concat은 목록 파일이 있는 폴더를 기준으로 경로를 풀고 위로 올라가는 경로를 거부하므로 루트에 둔다
            this.list = root.resolve("postprocess-" + job.token() + ".txt");
            this.packets = new PacketLog(directory, job.token());
        }

        @Override
        public FileScan inspect(RecordingSegment segment) throws PostprocessException {
            String path = segment.getRelativePath();
            budget.remaining();
            packets.startFile(segment.getId());
            FileScan scan;
            try {
                Mp4Boxes boxes = Mp4Boxes.read(root.resolve(path));
                scan = boxes.playable() ? scan(segment.getId(), path, boxes.damage())
                        : new FileScan(boxes.damage(), List.of(), TrackScan.EMPTY, TrackScan.EMPTY);
            } catch (IOException ex) {
                throw failed("녹화 파일을 읽지 못했다", ex);
            }
            scans.put(segment.getId(), scan);
            return scan;
        }

        private FileScan scan(long segmentId, String path, Damage structure) throws PostprocessException, IOException {
            List<TrackFormat> formats = formatsOf(path);
            if (formats == null) {
                return new FileScan(Damage.BROKEN, List.of(), TrackScan.EMPTY, TrackScan.EMPTY);
            }
            Map<MediaTrack, TrackScanner> scanners = new EnumMap<>(MediaTrack.class);
            for (MediaTrack track : MediaTrack.values()) {
                scanners.put(track, new TrackScanner(track));
            }
            boolean[] corrupt = new boolean[1];
            long[] videoSpan = {Long.MAX_VALUE, 0};
            PacketConsumer consumer = (track, packet, duration) -> {
                if (track == MediaTrack.VIDEO) {
                    videoSpan[0] = Math.min(videoSpan[0], packet.pts());
                    videoSpan[1] = Math.max(videoSpan[1], packet.pts() + duration);
                }
                scanners.get(track).add(packet.pts(), duration, packet.key());
                packets.add(track, packet);
            };
            // 영상이 없거나 지원하지 않는 구성이면 병합하지 않으므로 디코딩하지 않는다
            DamageScanner decoded = isDecodable(formats) ? new DamageScanner() : null;
            try {
                boolean readable = decoded == null ? readPackets(path, formats, corrupt, consumer)
                        : readDecoded(path, formats, corrupt, consumer, decoded);
                // 디코딩하지 않고 한 번 더 읽어 이번에는 끝까지 읽히면 파일이 아니라 프로그램이 도중에 죽은 것이다
                if (!readable && readPackets(path, formats, new boolean[1], (track, packet, duration) -> { })) {
                    throw new AnalysisException("ffprobe가 도중에 끝났다");
                }
                TrackScan video = scanners.get(MediaTrack.VIDEO).finish();
                TrackScan audio = scanners.get(MediaTrack.AUDIO).finish();
                // 끝이 잘린 파일이면 마지막 조각의 덜 써진 패킷이 하나 보이는 것이 정상이다
                if (!readable || corrupt[0] && structure != Damage.TAIL) {
                    requireAccessible(path);
                    return new FileScan(Damage.BROKEN, formats, video, audio);
                }
                if (decoded == null) {
                    return new FileScan(structure, formats, video, audio);
                }
                DamageScanner.Result damage = decoded.finish(video.endMicros());
                for (MediaTrack track : damage.undecoded()) {
                    requireMediaFault(path, track, formats);
                }
                if (video.isEmpty() && damage.videoFaulty() && videoSpan[0] < videoSpan[1]) {
                    // 키프레임의 앞부분까지 깨지면 키프레임 표시도 없다. 영상이 없는 파일이 아니라 모두 손상된 파일이다
                    video = new TrackScan(packets.count(MediaTrack.VIDEO, segmentId), videoSpan[0], videoSpan[1], List.of(),
                            List.of(), 0, 0);
                    return new FileScan(structure, formats, video, audio,
                            List.of(new Interval(videoSpan[0], videoSpan[1])), timesOf(damage.audio()));
                }
                packets.drop(MediaTrack.VIDEO, damage.video());
                packets.drop(MediaTrack.AUDIO, damage.audio());
                return new FileScan(structure, formats, video, audio,
                        videoTimesOf(damage.video(), packets.count(MediaTrack.VIDEO, segmentId)), timesOf(damage.audio()));
            } catch (AnalysisException ex) {
                // 미디어의 손상(LOST)이 아니라 처리 실패다(RC-D088 (5))
                throw failed("디코딩 결과를 분석하지 못했다(decode-analysis): " + ex.getMessage(), ex);
            }
        }

        private static boolean isDecodable(List<TrackFormat> formats) {
            return formats.stream().allMatch(format -> format.kind() != null)
                    && formats.stream().filter(format -> format.kind() == MediaTrack.VIDEO).map(TrackFormat::codec).toList()
                            .equals(List.of("h264"))
                    && formats.stream().filter(format -> format.kind() == MediaTrack.AUDIO).count() <= 1;
        }

        /** 마지막 화면의 길이를 모르면 그 손상의 길이는 0이다. 영상이 깨진 채 끝났다는 것을 잃지 않게 그것은 남긴다. */
        private static List<Interval> videoTimesOf(List<Range> ranges, long count) {
            return ranges.stream().filter(range -> range.startMicros() < range.endMicros() || range.to() == count)
                    .map(range -> new Interval(range.startMicros(), range.endMicros())).toList();
        }

        private static List<Interval> timesOf(List<Range> ranges) {
            return ranges.stream().filter(range -> range.startMicros() < range.endMicros())
                    .map(range -> new Interval(range.startMicros(), range.endMicros())).toList();
        }

        /** 파일을 읽지 못하는 것이 디스크나 권한의 문제이면 손상으로 세지 않는다. */
        private void requireAccessible(String path) throws IOException {
            try (FileChannel channel = FileChannel.open(root.resolve(path), StandardOpenOption.READ)) {
                channel.read(ByteBuffer.allocate(1), Math.max(0, channel.size() - 1));
            }
        }

        /**
         * 프레임이 하나도 나오지 않은 트랙을 다른 프로그램으로 다시 디코딩한다. 종료 코드가 아니라 디코더가 내용의 오류를 알렸는지로 손상을 확정하고, 아니면
         * 처리 실패다. 실행 실패, 시간 초과, 취소는 {@link #run}이 가린다.
         */
        private void requireMediaFault(String path, MediaTrack track, List<TrackFormat> formats)
                throws PostprocessException, IOException {
            requireAccessible(path);
            String codec = formats.stream().filter(format -> format.kind() == track).findFirst().orElseThrow().codec();
            List<String> command = new ArrayList<>(List.of(programs.ffmpegPath().toString(), "-nostdin", "-v", "error"));
            command.addAll(INPUT);
            command.addAll(List.of("-i", path, "-map", track == MediaTrack.VIDEO ? "0:v:0" : "0:a:0", "-f", "framecrc", "-"));
            long[] frames = new long[1];
            Result result = run(command, line -> frames[0] += line.startsWith("#") ? 0 : 1, () -> false);
            if (!isMediaFault(codec, frames[0], result.errorTail())) {
                throw new AnalysisException(track + " 프레임이 나오지 않은 이유가 파일의 손상인지 확인하지 못했다: frames=" + frames[0]
                        + ", exit=" + result.exitCode() + ", " + withoutPaths(result.errorTail()));
            }
        }

        /** @return 파일을 두 번 모두 열지 못했으면 null */
        private List<TrackFormat> formatsOf(String path) throws PostprocessException {
            List<TrackFormat> formats = readFormats(path);
            return formats != null ? formats : readFormats(path);
        }

        private List<TrackFormat> readFormats(String path) throws PostprocessException {
            List<TrackFormat> formats = new ArrayList<>();
            Result result = run(probe(path, "stream=codec_type,codec_name,sample_rate,channels,extradata_hash"), line -> {
                Map<String, String> stream = fieldsOf(line);
                String type = stream.getOrDefault("codec_type", "");
                MediaTrack kind = type.equals("video") ? MediaTrack.VIDEO : type.equals("audio") ? MediaTrack.AUDIO
                        : null;
                String details = kind == MediaTrack.AUDIO ? stream.get("sample_rate") + "/" + stream.get("channels")
                        + "/" + stream.get("extradata_hash") : "";
                formats.add(new TrackFormat(kind, stream.getOrDefault("codec_name", "unknown"), details));
            }, () -> false);
            return result.exitCode() == 0 ? formats : null;
        }

        /** @return 끝까지 읽었는지. 시각이 없거나 손상 표시가 붙은 패킷은 넘기지 않고 corrupt에 표시한다 */
        private boolean readPackets(String path, List<TrackFormat> formats, boolean[] corrupt, PacketConsumer consumer)
                throws PostprocessException {
            return run(probe(path, PACKET_ENTRIES), line -> readPacket(fieldsOf(line), formats, consumer,
                    track -> corrupt[0] = true), () -> false).exitCode() == 0;
        }

        /** 패킷을 훑으면서 모두 디코딩한다. 같은 파일을 두 번 읽지 않으려고 패킷, 프레임, 로그를 한 번에 받는다(RC-D088 (1)). */
        private boolean readDecoded(String path, List<TrackFormat> formats, boolean[] corrupt, PacketConsumer consumer,
                                    DamageScanner decoded) throws PostprocessException {
            List<String> command = new ArrayList<>(List.of(programs.ffprobePath().toString(), "-v", "quiet", "-threads", "1"));
            command.addAll(INPUT);
            command.addAll(List.of("-show_log", "48", "-show_entries", PACKET_ENTRIES
                    + ":frame=stream_index,pts_time,key_frame:log=level,message", "-show_data_hash", "CRC32", "-of",
                    "compact", path));
            return run(command, line -> {
                if (line.startsWith("packet|")) {
                    readPacket(fieldsOf(line), formats, (track, packet, duration) -> {
                        consumer.accept(track, packet, duration);
                        decoded.packet(track, packet.pts(), duration, packet.key());
                    }, track -> {
                        corrupt[0] = true;
                        decoded.skip(track);
                    });
                } else if (line.startsWith("frame|")) {
                    int log = line.indexOf("|log|");
                    Map<String, String> frame = fieldsOf(log < 0 ? line : line.substring(0, log));
                    decoded.frame(formats.get(Integer.parseInt(required(frame, "stream_index"))).kind(),
                            microsOf(frame.get("pts_time")), required(frame, "key_frame").equals("1"), line);
                } else {
                    decoded.more(line);
                }
            }, () -> false).exitCode() == 0;
        }

        private static void readPacket(Map<String, String> fields, List<TrackFormat> formats, PacketConsumer consumer,
                                       Consumer<MediaTrack> corrupt) {
            try {
                int index = Integer.parseInt(required(fields, "stream_index"));
                MediaTrack track = index < formats.size() ? formats.get(index).kind() : null;
                if (track == null) {
                    return;
                }
                Long pts = microsOf(fields.get("pts_time"));
                Long duration = microsOf(fields.get("duration_time"));
                String flags = fields.getOrDefault("flags", "");
                if (pts == null || flags.contains("C")) {
                    corrupt.accept(track);
                    return;
                }
                String hash = required(fields, "data_hash");
                consumer.accept(track, new Packet(pts, Integer.parseInt(required(fields, "size")),
                        Long.parseLong(hash.substring(hash.indexOf(':') + 1), 16), flags.contains("K")),
                        duration == null ? 0 : duration);
            } catch (NumberFormatException ex) {
                throw new AnalysisException("패킷의 값을 해석하지 못했다");
            } catch (IOException ex) {
                throw new UncheckedIOException(ex);
            }
        }

        private static String required(Map<String, String> fields, String name) {
            String value = fields.get(name);
            if (value == null) {
                throw new AnalysisException("출력에 " + name + "이 없다");
            }
            return value;
        }

        private List<String> probe(String path, String entries) {
            List<String> command = new ArrayList<>(List.of(programs.ffprobePath().toString(), "-v", "error"));
            command.addAll(INPUT);
            command.addAll(List.of("-show_entries", entries, "-show_data_hash", "CRC32", "-of", "compact=p=0", path));
            return command;
        }

        /** 병합 결과의 그 지점부터 3초를 오류 없이 디코딩하는지. 정상 파일도 오류 출력을 남길 수 있어 종료 코드로 판정하고, 두 번 모두 실패해야 한다. */
        private boolean decodes(String path, long fromMicros) throws PostprocessException {
            List<String> command = new ArrayList<>(List.of(programs.ffmpegPath().toString(), "-nostdin", "-v", "error",
                    "-xerror", "-fflags", "+discardcorrupt", "-ss",
                    String.format(Locale.ROOT, "%.3f", Math.max(0, fromMicros) / 1e6)));
            command.addAll(INPUT);
            command.addAll(List.of("-i", path, "-t", "3", "-map", "0:v", "-map", "0:a?", "-f", "null", "-"));
            return run(command, line -> { }, () -> false).exitCode() == 0
                    || run(command, line -> { }, () -> false).exitCode() == 0;
        }

        @Override
        public void merge(List<Long> segmentIds, long expectedBytes, LongPredicate mustStop) throws PostprocessException {
            merged = List.copyOf(segmentIds);
            Map<Long, String> paths = pathsById();
            boolean audio = scans.get(merged.get(0)).tracks().stream()
                    .anyMatch(track -> track.kind() == MediaTrack.AUDIO);
            List<String> command = new ArrayList<>(List.of(programs.ffmpegPath().toString(), "-nostdin", "-v", "error",
                    "-n", "-fflags", "+discardcorrupt", "-protocol_whitelist", "file", "-f", "concat", "-safe", "1",
                    "-i", list.getFileName().toString(), "-map", "0:v:0"));
            if (audio) {
                command.addAll(List.of("-map", "0:a:0"));
            }
            command.addAll(List.of("-c", "copy"));
            Map<Path, String> filters = new HashMap<>();
            for (MediaTrack track : audio ? MediaTrack.values() : new MediaTrack[]{MediaTrack.VIDEO}) {
                List<long[]> dropped = packets.droppedIn(merged, track);
                if (!dropped.isEmpty()) {
                    // 구간이 많으면 명령줄에 넣을 수 없어 파일로 준다
                    filters.put(dropPathOf(track), dropFilter(dropped));
                    command.addAll(List.of(track == MediaTrack.VIDEO ? "-/bsf:v" : "-/bsf:a",
                            directoryOf(job) + "/" + dropPathOf(track).getFileName()));
                }
            }
            command.addAll(List.of("-movflags", "+faststart", "-f", "mp4", partName));
            // 짧은 병합은 첫 확인 전에 끝날 수 있어 시작하기 직전에도 본다
            boolean[] noSpace = {mustStop.test(0)};
            long[] watched = {System.nanoTime()};
            Result result;
            try {
                packets.finish();
                if (noSpace[0]) {
                    throw new PostprocessException(Reason.NO_SPACE, "공간이 부족해 병합을 시작하지 않았다");
                }
                MergeRecord.write(directory, job.token(), expectedBytes, null);
                for (Map.Entry<Path, String> filter : filters.entrySet()) {
                    Files.writeString(filter.getKey(), filter.getValue(), StandardCharsets.US_ASCII,
                            StandardOpenOption.CREATE_NEW);
                }
                Files.writeString(list, merged.stream().map(id -> "file '" + paths.get(id) + "'\n")
                        .collect(Collectors.joining()), StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
                result = run(command, line -> { }, () -> {
                    if (System.nanoTime() - watched[0] < WATCH_NANOS) {
                        return false;
                    }
                    watched[0] = System.nanoTime();
                    noSpace[0] = mustStop.test(sizeOf(part));
                    return noSpace[0];
                }, process -> {
                    merging = process;
                    MergeRecord.write(directory, job.token(), expectedBytes, probe.identify(process).orElse(null));
                });
            } catch (IOException ex) {
                throw failed("병합을 준비하지 못했다", ex);
            }
            if (noSpace[0]) {
                throw new PostprocessException(Reason.NO_SPACE, "공간이 부족해 병합을 멈췄다");
            }
            if (result.exitCode() != 0) {
                throw new PostprocessException(Reason.FAILED, "병합의 종료 코드가 " + result.exitCode() + "이다: "
                        + withoutPaths(result.errorTail()));
            }
        }

        private Path dropPathOf(MediaTrack track) {
            return directory.resolve(job.token() + "." + track.name().toLowerCase(Locale.ROOT) + ".drop");
        }

        private static long sizeOf(Path path) {
            try {
                return Files.size(path);
            } catch (IOException ex) {
                return 0; // 아직 만들지 않았다. 남은 예상량을 전부로 본다
            }
        }

        @Override
        public Merged verify() throws PostprocessException {
            List<TrackFormat> formats = formatsOf(partName);
            if (formats == null) {
                throw new PostprocessException(Reason.FAILED, "병합 결과를 열지 못했다");
            }
            boolean[] corrupt = new boolean[1];
            long[] end = new long[1];
            List<Long> offsets;
            boolean readable;
            boolean grown;
            try (MergeComparison comparison = new MergeComparison(packets, merged)) {
                readable = readPackets(partName, formats, corrupt, (track, packet, duration) -> {
                    comparison.add(track, packet);
                    end[0] = Math.max(end[0], packet.pts() + duration);
                });
                offsets = comparison.finish();
                grown = comparison.hasGrownKeyFrame();
            } catch (MergeRejectedException ex) {
                throw failed("병합 결과가 입력과 다르다: " + ex.getMessage(), ex);
            } catch (AnalysisException ex) {
                throw failed("병합 결과를 분석하지 못했다(decode-analysis): " + ex.getMessage(), ex);
            } catch (IOException ex) {
                throw failed("병합 결과를 견주지 못했다", ex);
            }
            if (!readable || corrupt[0]) {
                throw new PostprocessException(Reason.FAILED, "병합 결과를 끝까지 읽지 못했다");
            }
            if (grown) {
                requireSameKeyFrames(formats);
            }
            for (int i = 0; i < offsets.size(); i++) {
                // 경계 앞 1.5초부터 뒤 1.5초까지. 첫 파일은 결과의 시작이다
                requireDecodable(offsets.get(i) - DECODE_MICROS / 2);
            }
            requireDecodable(end[0] - DECODE_MICROS);
            try {
                return new Merged(offsets, end[0] / 1_000, Files.size(part), hashOf(part),
                        Files.getLastModifiedTime(part).toInstant());
            } catch (IOException ex) {
                throw failed("병합 결과의 해시와 크기를 읽지 못했다", ex);
            }
        }

        /**
         * 커진 키프레임이 코덱 설정만 덧붙은 것인지 확인한다. 입력과 결과의 키프레임에 같은 필터로 설정을 붙이면 바이트까지 같아야 한다. 결과에 이미
         * 있는 설정은 그대로 두므로 덧붙은 설정이 그 파일의 것인지도 함께 드러난다.
         */
        private void requireSameKeyFrames(List<TrackFormat> formats) throws PostprocessException {
            if (formats.stream().noneMatch(format -> format.codec().equals("h264"))) {
                throw new PostprocessException(Reason.FAILED, "H.264가 아닌 키프레임이 커져 내용을 견줄 수 없다");
            }
            Map<Long, String> paths = pathsById();
            MessageDigest inputs = sha256();
            try (PacketLog.Reader log = packets.read(MediaTrack.VIDEO)) {
                for (Long id : merged) {
                    log.moveTo(id);
                    addKeyFrames(paths.get(id), inputs, () -> {
                        try {
                            return log.isNextKeyKept();
                        } catch (IOException ex) {
                            throw new UncheckedIOException(ex);
                        }
                    });
                }
            } catch (IOException ex) {
                throw failed("병합 결과의 키프레임을 견주지 못했다", ex);
            }
            MessageDigest result = sha256();
            addKeyFrames(partName, result, () -> true);
            if (!MessageDigest.isEqual(inputs.digest(), result.digest())) {
                throw new PostprocessException(Reason.FAILED, "병합 결과의 키프레임이 입력과 다르다");
            }
        }

        /**
         * 결과에 남는 키프레임마다 크기와 CRC32를 차례로 더한다. 조각 MP4에서는 키프레임이 아닌 것이 조금 섞여 나와 필터에서 한 번 더 거른다.
         *
         * @param kept 키프레임마다 한 번씩 부른다
         */
        private void addKeyFrames(String path, MessageDigest digest, BooleanSupplier kept) throws PostprocessException {
            List<String> command = new ArrayList<>(List.of(programs.ffmpegPath().toString(), "-nostdin", "-v", "error",
                    "-fflags", "+discardcorrupt", "-discard:v", "nokey"));
            command.addAll(INPUT);
            command.addAll(List.of("-i", path, "-map", "0:v:0", "-c", "copy", "-bsf:v",
                    "noise=drop=not(key),h264_mp4toannexb", "-f", "framehash", "-hash", "CRC32", "-"));
            Result result = run(command, line -> {
                if (!line.startsWith("#") && kept.getAsBoolean()) {
                    String[] fields = line.split(",");
                    digest.update((fields[4].strip() + "," + fields[5].strip() + "\n")
                            .getBytes(StandardCharsets.US_ASCII));
                }
            }, () -> false);
            if (result.exitCode() != 0) {
                throw new PostprocessException(Reason.FAILED, "키프레임을 읽지 못했다: " + withoutPaths(result.errorTail()));
            }
        }

        /** 큰 파일은 수십 초가 걸리므로 읽는 동안에도 취소와 제한 시간을 본다. */
        private String hashOf(Path path) throws IOException, PostprocessException {
            MessageDigest digest = sha256();
            byte[] buffer = new byte[1024 * 1024];
            try (InputStream content = Files.newInputStream(path)) {
                for (int read = content.read(buffer); read >= 0; read = content.read(buffer)) {
                    digest.update(buffer, 0, read);
                    budget.remaining();
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        }

        private static MessageDigest sha256() {
            try {
                return MessageDigest.getInstance("SHA-256");
            } catch (NoSuchAlgorithmException ex) {
                throw new IllegalStateException(ex); // 모든 Java가 제공한다
            }
        }

        private Map<Long, String> pathsById() {
            return job.segments().stream()
                    .collect(Collectors.toMap(RecordingSegment::getId, RecordingSegment::getRelativePath));
        }

        private void requireDecodable(long fromMicros) throws PostprocessException {
            if (!decodes(partName, fromMicros)) {
                throw new PostprocessException(Reason.FAILED, "병합 결과를 디코딩하지 못했다");
            }
        }

        @Override
        public String publish() throws PostprocessException {
            String name = job.token() + ".mp4";
            try {
                // DB에 확정한 뒤 전원이 꺼져도 내용이 남아 있어야 한다
                try (FileChannel channel = FileChannel.open(part, StandardOpenOption.WRITE)) {
                    channel.force(true);
                }
                Files.move(part, directory.resolve(name), StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException ex) {
                throw failed("결과 파일의 이름을 바꾸지 못했다", ex);
            }
            return directoryOf(job) + "/" + name;
        }

        private Result run(List<String> command, Consumer<String> line, BooleanSupplier stop)
                throws PostprocessException {
            return run(command, line, stop, process -> { });
        }

        private Result run(List<String> command, Consumer<String> line, BooleanSupplier stop,
                           ProgramRunner.StartListener onStart) throws PostprocessException {
            Result result;
            try {
                result = runner.run(command, root, budget.remaining(), line,
                        () -> budget.isCancelled() || stop.getAsBoolean(), onStart);
            } catch (IOException ex) {
                requireUsable();
                throw failed("FFmpeg를 실행하지 못했다", ex);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new PostprocessException(Reason.CANCELLED, "기다리는 스레드가 중단됐다", ex);
            }
            if (budget.isCancelled()) {
                throw new PostprocessException(Reason.CANCELLED, "취소됐다");
            }
            if (result.ending() == Ending.TIMED_OUT) {
                throw new PostprocessException(Reason.TIMED_OUT, "제한 시간을 넘겼다");
            }
            if (result.ending() == Ending.EXITED && result.exitCode() != 0) {
                requireUsable();
            }
            return result;
        }

        /** 프로그램이 실패했을 때 파일의 손상이나 처리 실패로 세기 전에 부른다. */
        private void requireUsable() throws PostprocessException {
            if (!environment.recheck()) {
                throw new PostprocessException(Reason.UNAVAILABLE, "FFmpeg를 쓸 수 없다");
            }
        }

        @Override
        public void close() {
            packets.delete();
            if (merging != null && merging.isAlive()) {
                log.error("병합 프로세스가 끝나지 않아 임시 파일과 기록을 남긴다: recordingId={}", job.recordingId());
                return;
            }
            // 기록은 맨 뒤에 지운다. 앞의 파일이 남으면 다음 정리가 기록으로 종료를 증명한다
            for (Path path : List.of(list, part, dropPathOf(MediaTrack.VIDEO), dropPathOf(MediaTrack.AUDIO),
                    directory.resolve(job.token() + MergeRecord.WRITING_SUFFIX), MergeRecord.pathOf(directory, job.token()))) {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ex) {
                    log.warn("후처리 임시 파일을 지우지 못했다: recordingId={}, type={}", job.recordingId(),
                            ex.getClass().getName());
                    return;
                }
            }
        }
    }
}
