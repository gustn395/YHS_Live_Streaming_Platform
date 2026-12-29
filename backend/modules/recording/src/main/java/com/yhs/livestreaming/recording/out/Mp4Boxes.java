package com.yhs.livestreaming.recording.out;

import com.yhs.livestreaming.recording.domain.FileScan.Damage;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Set;

/**
 * 조각난 MP4의 바깥 구조. 상자의 머리만 읽으므로 1시간 파일도 몇천 번의 짧은 읽기로 끝난다. FFmpeg는 잘린 파일과 깨진 파일에도 종료 코드 0을
 * 내므로(RC-D043 근거) 끝만 잘렸는지는 여기서 가린다.
 *
 * @param playable 재생 정보와 조각이 하나 이상 온전한지
 */
record Mp4Boxes(Damage damage, boolean playable) {

    /** MediaMTX가 쓰는 상자와 규격이 최상위에 허용하는 것. */
    private static final Set<String> KNOWN = Set.of("ftyp", "moov", "moof", "mdat", "styp", "sidx", "free", "skip",
            "mfra", "emsg", "prft");

    static Mp4Boxes read(Path file) throws IOException {
        try (FileChannel channel = FileChannel.open(file)) {
            long size = channel.size();
            boolean described = false;
            boolean fragment = false;
            boolean playable = false;
            long at = 0;
            while (at < size) {
                ByteBuffer head = read(channel, at, 16);
                if (head.remaining() < 8) {
                    return new Mp4Boxes(Damage.TAIL, playable);
                }
                long length = head.getInt() & 0xFFFFFFFFL;
                byte[] name = new byte[4];
                head.get(name);
                String type = new String(name, StandardCharsets.ISO_8859_1);
                if (!KNOWN.contains(type)) {
                    return new Mp4Boxes(Damage.BROKEN, playable);
                }
                long header = 8;
                if (length == 1) {
                    if (head.remaining() < 8) {
                        return new Mp4Boxes(Damage.TAIL, playable);
                    }
                    length = head.getLong();
                    header = 16;
                }
                if (length < header) {
                    return new Mp4Boxes(Damage.BROKEN, playable);
                }
                boolean complete = length <= size - at;
                described |= type.equals("moov") && complete;
                // 조각의 내용은 일부만 있어도 온전한 패킷까지 읽을 수 있다
                playable |= described && fragment && type.equals("mdat");
                fragment |= type.equals("moof") && complete;
                if (!complete) {
                    return new Mp4Boxes(Damage.TAIL, playable);
                }
                at += length;
            }
            return new Mp4Boxes(size == 0 ? Damage.TAIL : Damage.NONE, playable);
        }
    }

    private static ByteBuffer read(FileChannel channel, long position, int length) throws IOException {
        ByteBuffer buffer = ByteBuffer.allocate(length);
        while (buffer.hasRemaining()) {
            int read = channel.read(buffer, position + buffer.position());
            if (read < 0) {
                break;
            }
        }
        return buffer.flip();
    }
}
