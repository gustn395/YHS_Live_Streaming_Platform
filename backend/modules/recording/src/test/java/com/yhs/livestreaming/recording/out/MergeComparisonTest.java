package com.yhs.livestreaming.recording.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.recording.domain.MediaTrack;
import com.yhs.livestreaming.recording.out.MergeComparison.MergeRejectedException;
import com.yhs.livestreaming.recording.out.PacketLog.Packet;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 병합이 패킷을 잃거나 늘리거나 시각을 옮겼는지(RC-D043 (2), RC-T013). */
class MergeComparisonTest {

    @TempDir
    Path directory;

    private PacketLog log;

    private record Added(MediaTrack track, Packet packet) {
    }

    private final List<Added> result = new ArrayList<>();

    /** 파일 두 개: 영상 3개와 음성 3개씩. 첫 파일은 키프레임이 아닌 영상으로 시작한다. */
    @BeforeEach
    void write() throws IOException {
        log = new PacketLog(directory, "t");
        for (int file = 0; file < 2; file++) {
            log.startFile(file + 1);
            for (int i = 0; i < 3; i++) {
                boolean key = file == 0 ? i == 1 : i == 0;
                log.add(MediaTrack.VIDEO, new Packet(i * 33_000L, 100 + i, 7L * file + i, key));
                log.add(MediaTrack.AUDIO, new Packet(i * 20_000L, 50, 70L * file + i, true));
                long offset = file * 100_000L;
                if (file == 1 || i > 0) {
                    result.add(new Added(MediaTrack.VIDEO, new Packet(offset + i * 33_000L, 100 + i, 7L * file + i, key)));
                }
                result.add(new Added(MediaTrack.AUDIO, new Packet(offset + i * 20_000L, 50, 70L * file + i, true)));
            }
        }
        log.finish();
    }

    private List<Long> compare() throws IOException {
        try (MergeComparison comparison = new MergeComparison(log, List.of(1L, 2L))) {
            for (Added added : result) {
                comparison.add(added.track(), added.packet());
            }
            return comparison.finish();
        }
    }

    private void change(int index, long pts, int size, long hash) {
        Added old = result.get(index);
        result.set(index, new Added(old.track(), new Packet(old.packet().pts() + pts, old.packet().size() + size,
                old.packet().hash() + hash, old.packet().key())));
    }

    @Test
    void returnsWhereEachFileStarts() throws IOException {
        assertThat(compare()).containsExactly(0L, 100_000L);
    }

    @Test
    void lostAndExtraPacketsAreRejected() throws IOException {
        Added last = result.remove(result.size() - 1);
        assertThatThrownBy(this::compare).isInstanceOf(MergeRejectedException.class);
        result.add(last);
        result.add(last);
        assertThatThrownBy(this::compare).isInstanceOf(MergeRejectedException.class);
        result.remove(result.size() - 1);
        result.remove(3);
        assertThatThrownBy(this::compare).as("중간에서 하나 빠짐").isInstanceOf(MergeRejectedException.class);
    }

    @Test
    void fiftyMillisecondsPassAndMoreIsRejected() throws IOException {
        change(3, 50_000, 0, 0);
        assertThat(compare()).hasSize(2);
        change(3, 1, 0, 0);
        assertThatThrownBy(this::compare).isInstanceOf(MergeRejectedException.class);
        change(3, -100_002, 0, 0);
        assertThatThrownBy(this::compare).isInstanceOf(MergeRejectedException.class);
    }

    /** 병합하면 키프레임 앞에 코덱 설정이 더해진다. 커진 키프레임의 내용은 여기서 견주지 못하고, 그 밖에는 모두 같아야 한다. */
    @Test
    void onlyAVideoKeyFrameMayGrow() throws IOException {
        int secondFileKey = 5;
        assertThat(result.get(secondFileKey).packet().key()).isTrue();
        change(secondFileKey, 0, 44, 1);
        assertThat(compare()).hasSize(2);
        change(secondFileKey, 0, -45, 0);
        assertThatThrownBy(this::compare).as("줄어든 키프레임").isInstanceOf(MergeRejectedException.class);
        change(secondFileKey, 0, 1, 0);
        assertThatThrownBy(this::compare).as("크기가 같고 내용이 다른 키프레임").isInstanceOf(MergeRejectedException.class);
        change(secondFileKey, 0, 0, -1);
        change(0, 0, 0, 1);
        assertThatThrownBy(this::compare).as("음성 내용이 다름").isInstanceOf(MergeRejectedException.class);
    }

    /** 두 번째 트랙을 열지 못하면 먼저 연 것도 닫는다. */
    @Test
    void closesWhatItOpenedWhenItCannotStart() throws IOException {
        List<PacketLog.Reader> opened = new ArrayList<>();
        PacketLog failing = new PacketLog(directory, "f") {
            @Override
            Reader read(MediaTrack track) throws IOException {
                if (!opened.isEmpty()) {
                    throw new IOException("second");
                }
                Reader reader = super.read(track);
                opened.add(reader);
                return reader;
            }
        };
        failing.startFile(1);
        failing.finish();
        assertThatThrownBy(() -> new MergeComparison(failing, List.of(1L))).isInstanceOf(IOException.class)
                .hasMessage("second");
        assertThatThrownBy(() -> opened.get(0).next()).isInstanceOf(IOException.class).hasMessageContaining("losed");
    }

    @Test
    void skipsFilesThatWereNotMerged() throws IOException {
        result.removeIf(added -> added.packet().pts() < 100_000);
        try (MergeComparison comparison = new MergeComparison(log, List.of(2L))) {
            for (Added added : result) {
                comparison.add(added.track(), added.packet());
            }
            assertThat(comparison.finish()).containsExactly(100_000L);
        }
    }
}
