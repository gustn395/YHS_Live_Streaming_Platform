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
    }
}
