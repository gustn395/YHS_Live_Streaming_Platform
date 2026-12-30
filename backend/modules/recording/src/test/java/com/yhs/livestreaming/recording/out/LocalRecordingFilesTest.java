package com.yhs.livestreaming.recording.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.Assertions.within;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.yhs.livestreaming.recording.app.DeleteResult;
import com.yhs.livestreaming.recording.app.FileLookup;
import com.yhs.livestreaming.recording.app.FolderListing;
import com.yhs.livestreaming.recording.app.ObservedFile;
import com.yhs.livestreaming.recording.app.RecordingProperties;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 실제 파일시스템에서 경로 검증·부재와 조회 실패의 구분·삭제 직전 확인(RC-D015 (2), RC-D033). RC-T008·RC-T012의 파일 몫이다. */
class LocalRecordingFilesTest {

    private static final String HEX = "0123456789abcdef0123456789abcdef";
    private static final String NAME = "2026-12-27_09-00-00-000001_Z.mp4";
    private static final String FILE = "live/" + HEX + "/" + NAME;
    private static final Instant MODIFIED = Instant.parse("2026-12-27T09:00:10.123456700Z");
    private static final Instant MODIFIED_MICROS = Instant.parse("2026-12-27T09:00:10.123456Z");

    @TempDir
    private Path temp;
    private Path root;
    private Path directory;
    private LocalRecordingFiles files;

    @BeforeEach
    void setUp() throws IOException {
        root = Files.createDirectory(temp.resolve("recordings"));
        directory = root.resolve("live").resolve(HEX);
        files = files(root);
    }

    private static LocalRecordingFiles files(Path root) {
        return new LocalRecordingFiles(new RecordingProperties("hook-secret-0123456789abcdefghijklm",
                "streaming-secret-0123456789abcdefgh", "api-secret-0123456789abcdefghijklmno", root, null, null, null,
                null, null, null, null, null));
    }

    private Path write(Path path) throws IOException {
        Files.createDirectories(path.getParent());
        Files.write(path, new byte[7]);
        Files.setLastModifiedTime(path, FileTime.from(MODIFIED));
        return path;
    }

    /** 디렉터리 링크를 만든다. Windows에서 권한이 없으면 junction을 쓴다. */
    private static void linkDirectory(Path link, Path target) throws Exception {
        try {
            Files.createSymbolicLink(link, target);
        } catch (IOException | UnsupportedOperationException ex) {
            int exit = new ProcessBuilder("cmd", "/c", "mklink", "/J", link.toString(), target.toString())
                    .redirectErrorStream(true).start().waitFor();
            assumeTrue(exit == 0, "링크를 만들 수 없는 환경");
        }
    }

    @Test
    void measuresTheFileSystemOfTheRoot() throws IOException {
        assertThat(files.usableBytes().orElseThrow()).isCloseTo(Files.getFileStore(root).getUsableSpace(), within(1_000_000_000L));
    }

    @Test
    void missingOrUnsetRootIsUnknownNotEmpty() {
        for (LocalRecordingFiles broken : new LocalRecordingFiles[] {files(null), files(temp.resolve("none"))}) {
            assertThat(broken.usableBytes()).isEmpty();
            assertThat(broken.list(HEX).readable()).isFalse();
            assertThat(broken.find(FILE).status()).isEqualTo(FileLookup.Status.UNREADABLE);
            assertThat(broken.delete(FILE, 7, MODIFIED_MICROS)).isEqualTo(DeleteResult.FAILED);
        }
    }

    @Test
    void missingFolderOrFileIsMissingWhenTheRootIsReadable() {
        assertThat(files.list(HEX)).isEqualTo(FolderListing.of(List.of()));
        assertThat(files.find(FILE).status()).isEqualTo(FileLookup.Status.MISSING);
        assertThat(files.delete(FILE, 7, MODIFIED_MICROS)).isEqualTo(DeleteResult.MISSING);
    }

    @Test
    void listsOnlyRecordingFilesOfThatBroadcast() throws IOException {
        write(directory.resolve(NAME));
        write(directory.resolve("note.txt"));
        Files.createDirectory(directory.resolve("2026-12-27_09-00-00-000002_Z.mp4"));
        write(root.resolve("live/ffffffffffffffffffffffffffffffff").resolve(NAME));

        FolderListing listing = files.list(HEX);

        assertThat(listing.readable()).isTrue();
        assertThat(listing.files()).extracting(observed -> observed.file().relativePath()).containsExactly(FILE);
        assertThat(listing.files()).extracting(ObservedFile::sizeBytes, ObservedFile::modifiedAt)
                .containsExactly(tuple(7L, MODIFIED_MICROS));
    }

    @Test
    void listsEveryBroadcastButNeverAnIncompleteList() throws Exception {
        assertThat(files.listAll()).as("녹화가 한 번도 없었다").contains(Set.of());
        assertThat(files.listFolders()).contains(Set.of());
        write(directory.resolve(NAME));
        String other = "f".repeat(32);
        write(directory.resolveSibling(other).resolve(NAME));
        write(directory.resolveSibling("not-a-broadcast").resolve(NAME));
        write(directory.resolve("other.txt"));
        assertThat(files.listAll()).contains(Set.of(FILE, "live/" + other + "/" + NAME));
        assertThat(files.listFolders()).contains(Set.of(directory.getFileName().toString(), other));

        linkDirectory(directory.resolveSibling("e".repeat(32)), directory);
        assertThat(files.listAll()).as("읽지 못한 폴더가 하나라도 있으면 목록이 아니다").isEmpty();
    }

    @Test
    void readsSizeAndModifiedTimeInDatabasePrecision() throws IOException {
        write(directory.resolve(NAME));

        assertThat(files.find(FILE)).isEqualTo(FileLookup.found(7, MODIFIED_MICROS));
    }

    @Test
    void deletesOnlyTheUnchangedFile() throws IOException {
        Path path = write(directory.resolve(NAME));

        assertThat(files.delete(FILE, 8, MODIFIED_MICROS)).isEqualTo(DeleteResult.CHANGED);
        assertThat(files.delete(FILE, 7, MODIFIED_MICROS.plusSeconds(1))).isEqualTo(DeleteResult.CHANGED);
        assertThat(path).exists();
        assertThat(files.delete(FILE, 7, MODIFIED_MICROS)).isEqualTo(DeleteResult.DELETED);
        assertThat(path).doesNotExist();
    }

    @Test
    void refusesALinkedBroadcastFolder() throws Exception {
        Path outside = Files.createDirectory(temp.resolve("outside"));
        Path secret = write(outside.resolve(NAME));
        Files.createDirectories(directory.getParent());
        linkDirectory(directory, outside);

        assertThat(files.find(FILE).status()).isEqualTo(FileLookup.Status.REJECTED);
        assertThat(files.list(HEX).files()).isEmpty();
        assertThat(files.list(HEX).readable()).isFalse();
        assertThat(files.delete(FILE, 7, MODIFIED_MICROS)).isEqualTo(DeleteResult.FAILED);
        assertThat(secret).exists();
    }

    @Test
    void refusesALinkedFile() throws Exception {
        Path secret = write(temp.resolve("secret.mp4"));
        Files.createDirectories(directory);
        try {
            Files.createSymbolicLink(directory.resolve(NAME), secret);
        } catch (IOException ex) {
            assumeTrue(false, "파일 심볼릭 링크를 만들 수 없는 환경");
        }

        assertThat(files.find(FILE).status()).isEqualTo(FileLookup.Status.REJECTED);
        assertThat(files.list(HEX).files()).isEmpty();
        assertThat(files.delete(FILE, 7, MODIFIED_MICROS)).isEqualTo(DeleteResult.FAILED);
        assertThat(secret).exists();
    }

    @Test
    void refusesADirectoryNamedLikeAFile() throws IOException {
        Files.createDirectories(directory.resolve(NAME));

        assertThat(files.find(FILE).status()).isEqualTo(FileLookup.Status.REJECTED);
    }

    @Test
    void refusesPathsThatEscapeTheRoot() throws IOException {
        write(temp.resolve("secret.mp4"));

        assertThat(files.find("../secret.mp4").status()).isEqualTo(FileLookup.Status.REJECTED);
        assertThat(files.delete("../secret.mp4", 7, MODIFIED_MICROS)).isEqualTo(DeleteResult.FAILED);
        assertThat(temp.resolve("secret.mp4")).exists();
    }

    @Test
    void acceptsARootThatIsItselfALink() throws Exception {
        write(directory.resolve(NAME));
        Path link = temp.resolve("link");
        linkDirectory(link, root);

        assertThat(files(link).find(FILE).isFound()).isTrue();
    }
}
