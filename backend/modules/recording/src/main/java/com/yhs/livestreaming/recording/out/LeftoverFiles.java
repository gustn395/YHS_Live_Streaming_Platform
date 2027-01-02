package com.yhs.livestreaming.recording.out;

import com.yhs.livestreaming.recording.app.PostprocessMedia.Leftovers;
import com.yhs.livestreaming.recording.app.PostprocessMedia.UnprovenMerge;
import com.yhs.livestreaming.recording.domain.RecordingFile;
import java.io.IOException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.LongSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 끝나지 않은 후처리가 남긴 파일을 찾고, 끝난 것이 증명된 작업의 임시 파일만 지운다(RC-D065 (2)). 후처리 스레드가 처리 중인 작업이 없을 때만 부른다.
 * 그래서 보이는 임시 파일은 모두 이전 실행의 것이다.
 *
 * <p>이름이 정확히 맞는 일반 파일만 다룬다. 링크를 따라가지 않고, 결과 파일은 지우지 않고 알리기만 한다.
 */
class LeftoverFiles {

    private static final Logger log = LoggerFactory.getLogger(LeftoverFiles.class);
    /** 임시 파일을 지우기 전에 크기와 수정 시각이 그대로여야 하는 시간. */
    private static final long QUIET = Duration.ofSeconds(30).toNanos();
    private static final String TOKEN = "([0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12})";
    private static final Pattern IN_FOLDER =
            Pattern.compile(TOKEN + "(\\.part|\\.merge|\\.merge\\.new|\\.video\\.log|\\.audio\\.log|\\.video\\.drop|\\.audio\\.drop|\\.mp4)");
    private static final Pattern MERGE_LIST = Pattern.compile("postprocess-" + TOKEN + "\\.txt");

    private record Look(long size, FileTime modifiedAt, long since) {
    }

    private static final class Job {
        private String streamPathId;
        private Path directory;
        private Path part;
        private boolean merging;
        private final List<Path> files = new ArrayList<>();
    }

    private final Path root;
    private final ProcessProbe probe;
    private final LongSupplier nanos;
    private Map<Path, Look> looks = new HashMap<>();

    LeftoverFiles(Path root, ProcessProbe probe, LongSupplier nanos) {
        this.root = root;
        this.probe = probe;
        this.nanos = nanos;
    }

    /** @return 폴더를 끝까지 읽지 못했으면 비어 있다. 그러면 아무것도 지우지 않는다 */
    Optional<Leftovers> sweep() {
        Map<String, Job> jobs = new TreeMap<>();
        List<String> results = new ArrayList<>();
        try {
            Path real = root.toRealPath();
            findMergeLists(real, jobs);
            Path processed = real.resolve(FfmpegPostprocessMedia.DIRECTORY);
            if (Files.notExists(processed, LinkOption.NOFOLLOW_LINKS)) {
                return Optional.of(clean(jobs, results));
            }
            requireReal(processed);
            try (DirectoryStream<Path> folders = Files.newDirectoryStream(processed)) {
                for (Path folder : folders) {
                    if (RecordingFile.isStreamPathId(folder.getFileName().toString())) {
                        requireReal(folder);
                        findFiles(folder, jobs, results);
                    }
                }
            }
        } catch (IOException | DirectoryIteratorException ex) {
            log.warn("후처리가 남긴 파일을 확인하지 못했다: type={}", ex.getClass().getName());
            return Optional.empty();
        }
        return Optional.of(clean(jobs, results));
    }

    private static void requireReal(Path directory) throws IOException {
        if (!directory.toRealPath().equals(directory)) {
            throw new IOException("후처리 폴더가 녹화 루트 안의 실제 폴더가 아니다");
        }
    }

    private static void findMergeLists(Path real, Map<String, Job> jobs) throws IOException {
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(real, "postprocess-*.txt")) {
            for (Path entry : entries) {
                Matcher name = MERGE_LIST.matcher(entry.getFileName().toString());
                if (name.matches() && Files.isRegularFile(entry, LinkOption.NOFOLLOW_LINKS)) {
                    Job job = jobs.computeIfAbsent(name.group(1), token -> new Job());
                    job.files.add(entry);
                    job.merging = true;
                }
            }
        }
    }

    private static void findFiles(Path folder, Map<String, Job> jobs, List<String> results) throws IOException {
        String streamPathId = folder.getFileName().toString();
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(folder)) {
            for (Path entry : entries) {
                Matcher name = IN_FOLDER.matcher(entry.getFileName().toString());
                if (!name.matches() || !Files.isRegularFile(entry, LinkOption.NOFOLLOW_LINKS)) {
                    continue;
                }
                String suffix = name.group(2);
                if (suffix.equals(".mp4")) {
                    results.add(FfmpegPostprocessMedia.DIRECTORY + "/" + streamPathId + "/" + entry.getFileName());
                    continue;
                }
                Job job = jobs.computeIfAbsent(name.group(1), token -> new Job());
                job.streamPathId = streamPathId;
                job.directory = folder;
                job.files.add(entry);
                job.merging |= !suffix.endsWith(".log");
                if (suffix.equals(".part")) {
                    job.part = entry;
                }
            }
        }
    }

    private Leftovers clean(Map<String, Job> jobs, List<String> results) {
        List<UnprovenMerge> unproven = new ArrayList<>();
        Map<Path, Look> before = looks;
        looks = new HashMap<>();
        boolean pending = false;
        for (Map.Entry<String, Job> entry : jobs.entrySet()) {
            Job job = entry.getValue();
            MergeRecord record = job.directory == null ? null
                    : MergeRecord.read(job.directory, entry.getKey()).orElse(null);
            // 병합을 시작한 적이 없으면 파일을 쓴 것은 이미 끝난 Backend다
            if (job.merging && (record == null || record.process() == null || !probe.hasEnded(record.process()))) {
                unproven.add(new UnprovenMerge(job.streamPathId, entry.getKey(),
                        record == null ? null : record.expectedBytes(), sizeOf(job.part)));
                continue;
            }
            // 기록을 먼저 지우면 도중에 실패했을 때 나머지의 종료를 증명할 수 없다. 모두 조용할 때 기록을 맨 뒤에 지운다
            boolean quiet = true;
            for (Path file : job.files) {
                quiet &= isQuiet(file, before);
            }
            pending |= !quiet || !deleteAll(job.files);
        }
        return new Leftovers(List.copyOf(unproven), List.copyOf(results), pending);
    }

    private static Long sizeOf(Path part) {
        try {
            return part == null ? null : Files.size(part);
        } catch (IOException ex) {
            return null;
        }
    }

    private boolean isQuiet(Path file, Map<Path, Look> before) {
        try {
            BasicFileAttributes now = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            Look last = before.get(file);
            boolean same = last != null && last.size() == now.size() && last.modifiedAt().equals(now.lastModifiedTime());
            Look look = new Look(now.size(), now.lastModifiedTime(), same ? last.since() : nanos.getAsLong());
            looks.put(file, look);
            return nanos.getAsLong() - look.since() >= QUIET;
        } catch (NoSuchFileException ex) {
            return true;
        } catch (IOException ex) {
            return false;
        }
    }

    private static boolean deleteAll(List<Path> files) {
        List<Path> recordLast = files.stream().sorted((a, b) -> Boolean.compare(isRecord(a), isRecord(b))).toList();
        for (Path file : recordLast) {
            try {
                Files.deleteIfExists(file);
            } catch (IOException ex) {
                log.warn("끝난 후처리의 임시 파일을 지우지 못했다(다시 한다): type={}", ex.getClass().getName());
                return false;
            }
        }
        log.info("끝난 후처리의 임시 파일을 지웠다: count={}", files.size());
        return true;
    }

    private static boolean isRecord(Path file) {
        return file.getFileName().toString().endsWith(MergeRecord.SUFFIX);
    }
}
