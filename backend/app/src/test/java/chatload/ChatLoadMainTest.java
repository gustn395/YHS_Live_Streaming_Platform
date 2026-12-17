package chatload;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ChatLoadMainTest {

    @TempDir
    private Path parent;

    @Test
    void emptyItemsAreKeptSoThatTheyAreReportedAsAborted() {
        assertThat(ChatLoadMain.items(",")).containsExactly("", "");
        assertThat(ChatLoadMain.items("10x10@0,")).containsExactly("10x10@0", "");
    }

    @Test
    void executionsStartedAtTheSameTimeDoNotShareAnOutputDirectory() throws Exception {
        Path first = ChatLoadMain.outputDirectory(parent.resolve("chatload"));
        Path second = ChatLoadMain.outputDirectory(parent.resolve("chatload"));

        assertThat(first).isDirectory().isNotEqualTo(second);
        assertThat(first.getFileName().toString()).matches("\\d{8}-\\d{6}-.+");
    }
}
