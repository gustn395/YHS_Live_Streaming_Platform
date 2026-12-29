package com.yhs.livestreaming.recording.out;

import com.yhs.livestreaming.recording.domain.MediaTrack;
import com.yhs.livestreaming.recording.out.PacketLog.Packet;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * 병합 결과의 패킷을 입력의 패킷과 차례로 견준다(RC-D043 (2)). 트랙마다 개수·순서·내용이 같고, 같은 파일의 모든 패킷이 두 트랙 모두 같은 만큼
 * 옮겨졌어야 한다. 옮겨진 정도가 50ms 넘게 흔들리면 거부한다.
 *
 * <p>예외 두 가지: 결과가 시작하기 전의 재생할 수 없는 영상(키프레임 앞)은 FFmpeg가 버린다. 코덱 설정이 다른 파일은 영상 키프레임에 설정이
 * 덧붙어 커진다.
 */
class MergeComparison implements AutoCloseable {

    /** 병합 결과가 입력과 다르다. */
    static class MergeRejectedException extends RuntimeException {

        MergeRejectedException(String message) {
            super(message);
        }
    }

    private static final long MAX_SHIFT = 50_000;

    private class Cursor {
        private final MediaTrack track;
        private final PacketLog.Reader reader;
        private int file = -1;
        private long left;
        private boolean started;

        Cursor(MediaTrack track) throws IOException {
            this.track = track;
            this.reader = log.read(track);
        }

        /** 다음에 나와야 할 패킷. 더 없으면 null이다. */
        Packet next() throws IOException {
            while (left == 0) {
                if (file + 1 == segmentIds.size()) {
                    return null;
                }
                left = reader.moveTo(segmentIds.get(++file));
            }
            left--;
            return reader.next();
        }

        Packet nextPlayable() throws IOException {
            Packet packet = next();
            while (!started && track == MediaTrack.VIDEO && packet != null && !packet.key()) {
                packet = next();
            }
            started = true;
            return packet;
        }
    }

    private final PacketLog log;
    private final List<Long> segmentIds;
    private final Long[] offsets;
    private final Map<MediaTrack, Cursor> cursors = new EnumMap<>(MediaTrack.class);

    MergeComparison(PacketLog log, List<Long> segmentIds) throws IOException {
        this.log = log;
        this.segmentIds = segmentIds;
        this.offsets = new Long[segmentIds.size()];
        for (MediaTrack track : MediaTrack.values()) {
            cursors.put(track, new Cursor(track));
        }
    }

    void add(MediaTrack track, Packet merged) throws IOException {
        Cursor cursor = cursors.get(track);
        Packet input = cursor.nextPlayable();
        if (input == null) {
            throw new MergeRejectedException(track + " 패킷이 입력보다 많다");
        }
        boolean same = merged.size() == input.size() && merged.hash() == input.hash();
        boolean configured = track == MediaTrack.VIDEO && input.key() && merged.key() && merged.size() > input.size();
        if (!same && !configured) {
            throw new MergeRejectedException(track + " 패킷의 내용이나 순서가 입력과 다르다");
        }
        long shift = merged.pts() - input.pts();
        if (offsets[cursor.file] == null) {
            offsets[cursor.file] = shift;
        } else if (Math.abs(shift - offsets[cursor.file]) > MAX_SHIFT) {
            throw new MergeRejectedException(track + " 시각이 50ms 넘게 옮겨졌다");
        }
    }

    /** @return 파일마다 옮겨진 정도 */
    List<Long> finish() throws IOException {
        for (Cursor cursor : cursors.values()) {
            if (cursor.nextPlayable() != null) {
                throw new MergeRejectedException(cursor.track + " 패킷이 입력보다 적다");
            }
        }
        if (Arrays.asList(offsets).contains(null)) {
            throw new MergeRejectedException("결과에 없는 파일이 있다");
        }
        return new ArrayList<>(Arrays.asList(offsets));
    }

    @Override
    public void close() throws IOException {
        for (Cursor cursor : cursors.values()) {
            cursor.reader.close();
        }
    }
}
