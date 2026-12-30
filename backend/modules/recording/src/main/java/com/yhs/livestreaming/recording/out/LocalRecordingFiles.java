package com.yhs.livestreaming.recording.out;

import com.yhs.livestreaming.recording.app.DeleteResult;
import com.yhs.livestreaming.recording.app.FileLookup;
import com.yhs.livestreaming.recording.app.FolderListing;
import com.yhs.livestreaming.recording.app.ObservedFile;
import com.yhs.livestreaming.recording.app.RecordingFiles;
import com.yhs.livestreaming.recording.app.RecordingProperties;
import com.yhs.livestreaming.recording.domain.RecordingFile;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 녹화 루트의 실제 파일(RC-D015 (2)). 부를 때마다 실제 경로를 다시 풀어 루트 안인지 확인하고, 링크(Windows junction 포함)와 일반 파일이
 * 아닌 것은 거부한다. 루트를 읽지 못하는 것과 파일이 없는 것을 구분한다. 수정 시각은 DB 정밀도(마이크로초)로 맞춘다.
 */
@Component
public class LocalRecordingFiles implements RecordingFiles {

    private static final Logger log = LoggerFactory.getLogger(LocalRecordingFiles.class);

    private final Path root;

    public LocalRecordingFiles(RecordingProperties properties) {
        this.root = properties.root();
        if (root == null) {
            log.warn("RECORDING_ROOT가 없다. 디스크 여유를 알 수 없어 신규 녹화를 제한하고, 진행 중 녹화도 조회 실패 기준에 따라 멈춘다");
        }
    }

    @Override
    public OptionalLong usableBytes() {
        try {
            Optional<Path> real = realRoot();
            return real.isEmpty() ? OptionalLong.empty()
                    : OptionalLong.of(Files.getFileStore(real.get()).getUsableSpace());
        } catch (IOException ex) {
            return OptionalLong.empty();
        }
    }

    @Override
    public FolderListing list(String streamPathId) {
        String relative = RecordingFile.directoryOf(streamPathId);
        try {
            Optional<Path> real = realRoot();
            if (real.isEmpty()) {
                return FolderListing.unreadable();
            }
            Path directory = real.get().resolve(relative);
            if (!isReal(directory)) {
                log.warn("방송의 녹화 폴더가 루트 안의 실제 폴더가 아니다");
                return FolderListing.unreadable();
            }
            List<ObservedFile> found = new ArrayList<>();
            try (DirectoryStream<Path> entries = Files.newDirectoryStream(directory)) {
                for (Path entry : entries) {
                    Optional<RecordingFile> file = RecordingFile.fromName(streamPathId, entry.getFileName().toString());
                    if (file.isEmpty()) {
                        continue;
                    }
                    BasicFileAttributes attributes = attributes(entry);
                    if (attributes.isRegularFile()) {
                        found.add(new ObservedFile(file.get(), attributes.size(), modifiedAt(attributes)));
                    }
                }
            }
            return FolderListing.of(found);
        } catch (NoSuchFileException ex) {
            // 폴더가 아직 없으면 파일이 없는 것이다. 읽는 사이 파일이나 루트가 사라졌으면 믿을 수 없는 목록이다
            return isMissing(relative) ? FolderListing.of(List.of()) : FolderListing.unreadable();
        } catch (IOException | DirectoryIteratorException ex) {
            return FolderListing.unreadable();
        }
    }

    @Override
    public Optional<Set<String>> listFolders() {
        try {
            Optional<Path> real = realRoot();
            if (real.isEmpty()) {
                return Optional.empty();
            }
            if (isMissing(RecordingFile.LIVE_DIRECTORY)) {
                return Optional.of(Set.of());
            }
            Path live = real.get().resolve(RecordingFile.LIVE_DIRECTORY);
            if (!isReal(live)) {
                return Optional.empty();
            }
            Set<String> found = new HashSet<>();
            try (DirectoryStream<Path> entries = Files.newDirectoryStream(live)) {
                for (Path entry : entries) {
                    String name = entry.getFileName().toString();
                    if (RecordingFile.isStreamPathId(name)) {
                        found.add(name);
                    }
                }
            }
            return Optional.of(found);
        } catch (IOException | DirectoryIteratorException ex) {
            return Optional.empty();
        }
    }

    @Override
    public Optional<Set<String>> listAll() {
        Optional<Set<String>> folders = listFolders();
        if (folders.isEmpty()) {
            return Optional.empty();
        }
        Set<String> found = new HashSet<>();
        for (String streamPathId : folders.get()) {
            FolderListing listing = list(streamPathId);
            if (!listing.readable()) {
                return Optional.empty();
            }
            listing.files().forEach(observed -> found.add(observed.file().relativePath()));
        }
        return Optional.of(found);
    }

    /** 루트는 읽히는데 그 폴더만 없는지. */
    private boolean isMissing(String relative) {
        try {
            Optional<Path> real = realRoot();
            return real.isPresent() && Files.notExists(real.get().resolve(relative), LinkOption.NOFOLLOW_LINKS);
        } catch (IOException ex) {
            return false;
        }
    }

    @Override
    public FileLookup find(String relativePath) {
        try {
            Optional<Path> real = realRoot();
            if (real.isEmpty()) {
                return FileLookup.unreadable();
            }
            Path path = real.get().resolve(relativePath).normalize();
            if (!path.startsWith(real.get()) || path.equals(real.get())) {
                return FileLookup.rejected();
            }
            BasicFileAttributes attributes;
            try {
                attributes = attributes(path);
            } catch (NoSuchFileException ex) {
                return isMissing(relativePath) ? FileLookup.missing() : FileLookup.unreadable();
            }
            return attributes.isRegularFile() && isReal(path)
                    ? FileLookup.found(attributes.size(), modifiedAt(attributes)) : FileLookup.rejected();
        } catch (IOException ex) {
            return FileLookup.unreadable();
        }
    }

    @Override
    public DeleteResult delete(String relativePath, long expectedSize, Instant expectedModifiedAt) {
        FileLookup now = find(relativePath);
        return switch (now.status()) {
            case MISSING -> DeleteResult.MISSING;
            case UNREADABLE, REJECTED -> DeleteResult.FAILED;
            case FOUND -> now.sizeBytes() == expectedSize && now.modifiedAt().equals(expectedModifiedAt)
                    ? delete(relativePath) : DeleteResult.CHANGED;
        };
    }

    @Override
    public InputStream open(String relativePath) throws IOException {
        FileLookup now = find(relativePath);
        if (!now.isFound()) {
            throw new NoSuchFileException("recording file is " + now.status());
        }
        return Files.newInputStream(realRoot().orElseThrow(() -> new NoSuchFileException("root"))
                .resolve(relativePath), LinkOption.NOFOLLOW_LINKS);
    }

    private DeleteResult delete(String relativePath) {
        try {
            Files.delete(realRoot().orElseThrow(() -> new NoSuchFileException("root")).resolve(relativePath));
            return DeleteResult.DELETED;
        } catch (IOException ex) {
            return DeleteResult.FAILED;
        }
    }

    /** 실제 경로로 푼 루트. 설정이 없거나 폴더가 아니면 비어 있다. 루트 자체는 링크여도 된다(운영자가 정한 값). */
    private Optional<Path> realRoot() throws IOException {
        if (root == null) {
            return Optional.empty();
        }
        Path real = root.toRealPath();
        return Files.isDirectory(real) ? Optional.of(real) : Optional.empty();
    }

    /** 링크를 풀어도 같은 경로인지. 중간 폴더가 링크나 junction이면 달라진다. */
    private static boolean isReal(Path path) throws IOException {
        return path.toRealPath().equals(path);
    }

    private static BasicFileAttributes attributes(Path path) throws IOException {
        return Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
    }

    private static Instant modifiedAt(BasicFileAttributes attributes) {
        return attributes.lastModifiedTime().toInstant().truncatedTo(ChronoUnit.MICROS);
    }
}
