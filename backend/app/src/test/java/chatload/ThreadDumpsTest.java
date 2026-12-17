package chatload;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ThreadDumpsTest {

    private static final long SECOND = 1_000_000_000L;

    @TempDir
    private Path directory;

    private List<Path> files() throws IOException {
        try (Stream<Path> found = Files.list(directory)) {
            return found.sorted().toList();
        }
    }

    @Test
    void dumpsOnlyAboveTheQueueThresholdWithAMinimumInterval() throws Exception {
        ThreadDumps dumps = new ThreadDumps(directory);
        dumps.sampled(10_000, 0);
        assertThat(dumps.count()).isZero();

        dumps.sampled(10_001, SECOND);
        dumps.sampled(99_999, 11 * SECOND - 1);
        assertThat(dumps.count()).isEqualTo(1);
        dumps.sampled(10_001, 11 * SECOND);
        assertThat(dumps.count()).isEqualTo(2);

        assertThat(files()).hasSize(2);
        assertThat(Files.readString(files().get(0))).contains("outboundQueue=10001", "ThreadDumpsTest");
    }

    @Test
    void stopsAfterTheMaximum() throws Exception {
        ThreadDumps dumps = new ThreadDumps(directory);
        for (int i = 0; i < 10; i++) {
            dumps.sampled(20_000, i * 10 * SECOND);
        }
        assertThat(dumps.count()).isEqualTo(5);
        assertThat(files()).hasSize(5);
    }

    @Test
    void failedWriteDoesNotStopTheSampler() {
        ThreadDumps dumps = new ThreadDumps(directory.resolve("missing"));

        dumps.sampled(20_000, 0);

        assertThat(dumps.count()).isZero();
        assertThat(dumps.attempts()).isEqualTo(1);
    }

    @Test
    void failedWritesFollowTheSameIntervalAndMaximum() { // 저장하지 못해도 덤프하는 동안 서버는 멈춘다
        ThreadDumps dumps = new ThreadDumps(directory.resolve("missing"));
        dumps.sampled(20_000, SECOND);
        dumps.sampled(20_000, 11 * SECOND - 1);
        assertThat(dumps.attempts()).isEqualTo(1);

        for (int i = 1; i < 10; i++) {
            dumps.sampled(20_000, (1 + i * 10) * SECOND);
        }
        assertThat(dumps.attempts()).isEqualTo(5);
        assertThat(dumps.count()).isZero();
    }

    @Test
    void timeOfFailedAttemptsIsCounted() throws Exception {
        Path later = directory.resolve("later");
        ThreadDumps dumps = new ThreadDumps(later);
        dumps.sampled(20_000, 0);
        long failedNanos = dumps.totalNanos();
        assertThat(failedNanos).isPositive();

        Files.createDirectory(later);
        dumps.sampled(20_000, 10 * SECOND);

        assertThat(dumps.attempts()).isEqualTo(2);
        assertThat(dumps.count()).isEqualTo(1);
        assertThat(dumps.totalNanos()).isGreaterThan(failedNanos);
    }
}
