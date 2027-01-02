package com.yhs.livestreaming.recording.out;

import com.yhs.livestreaming.recording.domain.MediaTrack;
import com.yhs.livestreaming.recording.out.DamageScanner.Range;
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
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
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
    private final Map<MediaTrack, Map<Long, List<Range>>> dropped = new EnumMap<>(MediaTrack.class);
    /** 파일마다 첫 키프레임 앞에 있는 영상의 수. */
    private final Map<Long, Long> leadingFrames = new HashMap<>();
    private boolean keySeen;
    private long current;

    PacketLog(Path directory, String prefix) throws IOException {
        for (MediaTrack track : MediaTrack.values()) {
            Path path = directory.resolve(prefix + "." + track.name().toLowerCase(Locale.ROOT) + ".log");
            paths.put(track, path);
            counts.put(track, new LinkedHashMap<>());
            dropped.put(track, new HashMap<>());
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
        keySeen = false;
        counts.values().forEach(count -> count.put(segmentId, 0L));
    }

    void add(MediaTrack track, Packet packet) throws IOException {
        if (track == MediaTrack.VIDEO && !keySeen) {
            keySeen = packet.key();
            leadingFrames.merge(current, keySeen ? 0L : 1L, Long::sum);
        }
        DataOutputStream output = outputs.get(track);
        output.writeLong(packet.pts());
        output.writeInt(packet.size());
        output.writeLong(packet.hash());
        output.writeBoolean(packet.key());
        counts.get(track).merge(current, 1L, Long::sum);
    }

    /** 지금 파일에서 병합 결과에 넣지 않을 패킷(RC-D089 (1)). {@link Reader}는 이것을 건너뛴다. */
    void drop(MediaTrack track, List<Range> ranges) {
        dropped.get(track).put(current, ranges);
    }

    /**
     * 주어진 파일을 이어 붙였을 때 뺄 패킷의 번호. ffmpeg는 결과가 시작하기 전의 키프레임이 아닌 영상을 필터보다 앞에서 버리므로 그 뒤부터 센다.
     *
     * @return 시작과 끝(포함하지 않음)
     */
    List<long[]> droppedIn(List<Long> segmentIds, MediaTrack track) {
        List<long[]> numbers = new ArrayList<>();
        long base = 0;
        if (track == MediaTrack.VIDEO) {
            for (int i = 0; i < segmentIds.size(); i++) {
                long leading = leadingFrames.getOrDefault(segmentIds.get(i), 0L);
                base -= leading;
                if (leading < count(track, segmentIds.get(i))) {
                    break;
                }
            }
        }
        for (Long segmentId : segmentIds) {
            for (Range range : dropped.get(track).getOrDefault(segmentId, List.of())) {
                if (base + range.to() > 0) {
                    numbers.add(new long[]{Math.max(0, base + range.from()), base + range.to()});
                }
            }
            base += count(track, segmentId);
        }
        return numbers;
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
        private List<Range> skipped = List.of();
        private int range;
        private long index;
        private long size;

        private Reader(MediaTrack track, DataInputStream input) {
            this.track = track;
            this.input = input;
            this.files = counts.get(track).keySet().iterator();
        }

        /** 그 파일의 첫 패킷으로 옮긴다. @return 빼지 않은 패킷 수 */
        long moveTo(long segmentId) throws IOException {
            input.skipNBytes((size - index) * RECORD_BYTES);
            size = 0;
            index = 0;
            while (files.hasNext()) {
                long file = files.next();
                if (file == segmentId) {
                    size = count(track, file);
                    skipped = dropped.get(track).getOrDefault(file, List.of());
                    range = 0;
                    return size - skipped.stream().mapToLong(found -> found.to() - found.from()).sum();
                }
                input.skipNBytes(count(track, file) * RECORD_BYTES);
            }
            throw new EOFException("검사하지 않은 파일이다");
        }

        Packet next() throws IOException {
            Packet packet = read();
            while (isDropped()) {
                packet = read();
            }
            return packet;
        }

        /** 이 파일의 다음 키프레임으로 옮긴다. 뺄 것도 건너뛰지 않는다. @return 결과에 남는 것인지. 더 없으면 false다 */
        boolean isNextKeyKept() throws IOException {
            while (index < size) {
                if (read().key()) {
                    return !isDropped();
                }
            }
            return false;
        }

        /** 방금 읽은 패킷이 뺄 것인지. */
        private boolean isDropped() {
            while (range < skipped.size() && skipped.get(range).to() < index) {
                range++;
            }
            return range < skipped.size() && skipped.get(range).from() < index;
        }

        private Packet read() throws IOException {
            index++;
            return new Packet(input.readLong(), input.readInt(), input.readLong(), input.readBoolean());
        }

        @Override
        public void close() throws IOException {
            input.close();
        }
    }
}
