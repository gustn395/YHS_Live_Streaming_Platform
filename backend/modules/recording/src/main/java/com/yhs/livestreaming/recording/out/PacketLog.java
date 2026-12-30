package com.yhs.livestreaming.recording.out;

import com.yhs.livestreaming.recording.domain.MediaTrack;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Collection;
import java.util.EnumMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 입력 파일의 패킷 목록을 트랙마다 임시 파일에 적는다. 병합 결과와 하나씩 견주기 위한 것으로, 메모리에는 파일마다의 개수만 둔다(RC-D043 (4)).
 * 3시간 녹화에 약 17MB다.
 */
class PacketLog {

    static final int RECORD_BYTES = 21;

    /**
     * @param pts  표시 시각(마이크로초)
     * @param hash 내용의 CRC32
     */
    record Packet(long pts, int size, long hash, boolean key) {
    }

    private final Map<MediaTrack, Path> paths = new EnumMap<>(MediaTrack.class);
    private final Map<MediaTrack, DataOutputStream> outputs = new EnumMap<>(MediaTrack.class);
    private final Map<MediaTrack, Map<Long, Long>> counts = new EnumMap<>(MediaTrack.class);
    private long current;

    PacketLog(Path directory, String prefix) throws IOException {
        for (MediaTrack track : MediaTrack.values()) {
            Path path = directory.resolve(prefix + "." + track.name().toLowerCase(Locale.ROOT) + ".log");
            paths.put(track, path);
            counts.put(track, new LinkedHashMap<>());
        }
        try {
            for (MediaTrack track : MediaTrack.values()) {
                outputs.put(track, new DataOutputStream(new BufferedOutputStream(open(paths.get(track)), 1 << 16)));
            }
        } catch (IOException ex) {
            try {
                finish();
            } catch (IOException more) {
                ex.addSuppressed(more);
            }
            delete();
            throw ex;
        }
    }

    OutputStream open(Path path) throws IOException {
        return Files.newOutputStream(path, StandardOpenOption.CREATE_NEW);
    }

    void startFile(long segmentId) {
        current = segmentId;
        counts.values().forEach(count -> count.put(segmentId, 0L));
    }

    void add(MediaTrack track, Packet packet) throws IOException {
        DataOutputStream output = outputs.get(track);
        output.writeLong(packet.pts());
        output.writeInt(packet.size());
        output.writeLong(packet.hash());
        output.writeBoolean(packet.key());
        counts.get(track).merge(current, 1L, Long::sum);
    }

    /** 다 적었다. 여러 번 불러도 된다. */
    void finish() throws IOException {
        List<DataOutputStream> open = List.copyOf(outputs.values());
        outputs.clear();
        closeAll(open);
    }

    /** 하나를 닫지 못해도 나머지를 닫는다. 처음 실패를 던지고 나머지는 거기에 붙인다. */
    static void closeAll(Collection<? extends Closeable> resources) throws IOException {
        IOException failure = null;
        for (Closeable resource : resources) {
            try {
                resource.close();
            } catch (IOException ex) {
                if (failure == null) {
                    failure = ex;
                } else {
                    failure.addSuppressed(ex);
                }
            }
        }
        if (failure != null) {
            throw failure;
        }
    }

    void delete() {
        try {
            finish();
        } catch (IOException ex) {
            // 아래에서 지운다
        }
        for (Path path : paths.values()) {
            try {
                Files.deleteIfExists(path);
            } catch (IOException ex) {
                // 토큰이 든 임시 파일이라 다른 작업에 쓰이지 않는다. {@code LeftoverFiles}가 지운다
            }
        }
    }

    long count(MediaTrack track, long segmentId) {
        return counts.get(track).get(segmentId);
    }

    Reader read(MediaTrack track) throws IOException {
        return new Reader(track, new DataInputStream(new BufferedInputStream(
                Files.newInputStream(paths.get(track)), 1 << 16)));
    }

    /** 적은 순서대로 읽는다. 파일도 적은 순서대로만 고를 수 있다. */
    class Reader implements Closeable {

        private final MediaTrack track;
        private final DataInputStream input;
        private final Iterator<Long> files;

        private Reader(MediaTrack track, DataInputStream input) {
            this.track = track;
            this.input = input;
            this.files = counts.get(track).keySet().iterator();
        }

        /** 그 파일의 첫 패킷으로 옮긴다. @return 패킷 수 */
        long moveTo(long segmentId) throws IOException {
            while (files.hasNext()) {
                long file = files.next();
                if (file == segmentId) {
                    return count(track, file);
                }
                input.skipNBytes(count(track, file) * RECORD_BYTES);
            }
            throw new EOFException("검사하지 않은 파일이다");
        }

        Packet next() throws IOException {
            return new Packet(input.readLong(), input.readInt(), input.readLong(), input.readBoolean());
        }

        @Override
        public void close() throws IOException {
            input.close();
        }
    }
}
