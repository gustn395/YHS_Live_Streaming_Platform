package com.yhs.livestreaming.recording.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 임시 목록의 정리. 하나를 닫지 못해도 나머지를 닫고 지운다. */
class PacketLogTest {

    @TempDir
    Path directory;

    private final List<String> closed = new ArrayList<>();

    /** 닫을 때마다 실패하는 출력. failOpen번째 파일은 열지도 못한다. */
    private PacketLog log(int failOpen) throws IOException {
        int[] opened = new int[1];
        return new PacketLog(directory, "t") {
            @Override
            OutputStream open(Path path) throws IOException {
                if (++opened[0] == failOpen) {
                    throw new IOException("open");
                }
                return new FilterOutputStream(super.open(path)) {
                    @Override
                    public void close() throws IOException {
                        super.close();
                        closed.add(path.getFileName().toString());
                        throw new IOException("close " + closed.size());
                    }
                };
            }
        };
    }

    @Test
    void triesToCloseEveryOutputAndKeepsAllFailures() throws IOException {
        PacketLog log = log(0);
        assertThatThrownBy(log::finish).isInstanceOf(IOException.class).hasMessage("close 1")
                .satisfies(ex -> assertThat(ex.getSuppressed()).singleElement()
                        .satisfies(more -> assertThat(more).hasMessage("close 2")));
        assertThat(closed).containsExactly("t.video.log", "t.audio.log");

        assertThatCode(log::finish).as("다시 불러도 된다").doesNotThrowAnyException();
        log.delete();
        assertThat(directory).isEmptyDirectory();
    }

    @Test
    void aFailureToOpenIsNotHiddenAndLeavesNoFile() {
        assertThatThrownBy(() -> log(2)).isInstanceOf(IOException.class).hasMessage("open")
                .satisfies(ex -> assertThat(ex.getSuppressed()).singleElement()
                        .satisfies(more -> assertThat(more).hasMessage("close 1")));
        assertThat(closed).containsExactly("t.video.log");
        assertThat(directory).isEmptyDirectory();
    }
}
