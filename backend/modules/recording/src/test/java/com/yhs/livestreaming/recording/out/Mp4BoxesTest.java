package com.yhs.livestreaming.recording.out;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.recording.domain.FileScan.Damage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 파일의 바깥 구조로 끝만 잘렸는지 중간이 깨졌는지 가린다(RC-D043 (5)). */
class Mp4BoxesTest {

    @TempDir
    Path directory;

    private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();

    private Mp4BoxesTest box(String type, int payload) {
        bytes.writeBytes(ByteBuffer.allocate(8).putInt(8 + payload).put(type.getBytes(StandardCharsets.US_ASCII))
                .array());
        bytes.writeBytes(new byte[payload]);
        return this;
    }

    private Mp4Boxes read(int cut) throws IOException {
        byte[] all = bytes.toByteArray();
        return Mp4Boxes.read(Files.write(directory.resolve("a.mp4"), Arrays.copyOf(all, all.length - cut)));
    }

    @Test
    void completeFragmentsAreIntact() throws IOException {
        box("ftyp", 20).box("moov", 100).box("moof", 50).box("mdat", 500);
        assertThat(read(0)).isEqualTo(new Mp4Boxes(Damage.NONE, true));
    }

    @Test
    void onlyTheLastBoxMayBeShort() throws IOException {
        box("ftyp", 20).box("moov", 100).box("moof", 50).box("mdat", 500).box("moof", 50).box("mdat", 500);
        assertThat(read(1)).isEqualTo(new Mp4Boxes(Damage.TAIL, true));
        assertThat(read(505)).as("머리 8바이트도 안 남았다").isEqualTo(new Mp4Boxes(Damage.TAIL, true));
        assertThat(read(560)).as("moof가 잘렸다").isEqualTo(new Mp4Boxes(Damage.TAIL, true));
    }

    @Test
    void aFileWithoutAnyMediaIsNotDamaged() throws IOException {
        assertThat(read(0)).as("빈 파일").isEqualTo(new Mp4Boxes(Damage.TAIL, false));
        box("ftyp", 20).box("moov", 100);
        assertThat(read(0)).isEqualTo(new Mp4Boxes(Damage.NONE, false));
        assertThat(read(10)).isEqualTo(new Mp4Boxes(Damage.TAIL, false));
    }

    /** 알 수 없는 상자가 나오면 어디까지 온전한지 확정할 수 없다. */
    @Test
    void anUnknownBoxIsBroken() throws IOException {
        box("ftyp", 20).box("moov", 100).box("moof", 50).box("mdat", 500);
        bytes.writeBytes(new byte[64]);
        assertThat(read(0).damage()).as("0으로 채워진 끝").isEqualTo(Damage.BROKEN);
        box("moof", 50).box("mdat", 10);
        assertThat(read(0).damage()).isEqualTo(Damage.BROKEN);
    }

    @Test
    void aWrongSizeInTheMiddleIsBroken() throws IOException {
        box("ftyp", 20).box("moov", 100);
        bytes.writeBytes(ByteBuffer.allocate(8).putInt(4).put("moof".getBytes(StandardCharsets.US_ASCII)).array());
        box("mdat", 10);
        assertThat(read(0).damage()).isEqualTo(Damage.BROKEN);
    }

    @Test
    void readsLargeSizes() throws IOException {
        box("ftyp", 20).box("moov", 100).box("moof", 50);
        bytes.writeBytes(ByteBuffer.allocate(16).putInt(1).put("mdat".getBytes(StandardCharsets.US_ASCII))
                .putLong(16 + 100).array());
        bytes.writeBytes(new byte[100]);
        assertThat(read(0)).isEqualTo(new Mp4Boxes(Damage.NONE, true));
    }
}
