package com.yhs.livestreaming.recording.out;

import com.yhs.livestreaming.recording.domain.MediaTrack;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * ffprobe가 패킷, 프레임, 디코더 로그를 나온 순서대로 적은 것에서 손상 범위를 찾는다(RC-D088). 손상 범위를 로그로
 * 찾는 것은 이 클래스뿐이다. 영상 트랙은 H.264 하나, 음성은 최대 하나일 때만 쓴다.
 *
 * <p>영상은 디코딩 오류, 나오지 않은 프레임, 프레임 번호의 건너뜀이 손상이고, 오류 없이 디코딩된 다음 키프레임 직전까지다. 음성은 프레임이 나오지 않은
 * 패킷만 손상이다.
 *
 * <p>로그와 프레임을 모아 두지 않는다. 결과를 기다리는 영상 패킷은 재정렬 깊이까지만 두고, 남기는 것은 손상 범위뿐이다.
 */
class DamageScanner {

    /** 출력이 기대한 모양이 아니다. 파일의 손상과 구분한다. */
    static class AnalysisException extends RuntimeException {

        AnalysisException(String message) {
            super(message);
        }
    }

    /**
     * 연속한 패킷. 번호는 그 파일의 트랙 안에서 센다.
     *
     * @param to          포함하지 않는다
     * @param startMicros 손상이 시작한 시각. 시간을 세지 않는 범위이면 endMicros와 같다
     */
    record Range(long from, long to, long startMicros, long endMicros) {
    }

    /**
     * @param undecoded   패킷은 있는데 프레임이 하나도 나오지 않은 트랙. 손상인지 분석의 실패인지 여기서는 알 수 없다
     * @param videoFaulty 디코딩의 이상이 있었는지. 첫 키프레임 앞이라는 것만으로 뺀 범위는 이상이 아니다
     */
    record Result(List<Range> video, List<Range> audio, Set<MediaTrack> undecoded, boolean videoFaulty) {
    }

    /** H.264가 허용하는 재정렬. 뒤의 패킷이 이만큼 더 왔는데도 나오지 않은 프레임은 없는 것이다. */
    private static final int MAX_REORDER = 16;
    /** Opus 패킷 하나의 최대 길이. */
    private static final long MAX_AUDIO_PACKET = 120_000;
    /** 이보다 긴 간격은 화면이 멈춘 것일 수 있어 빠진 프레임의 시간으로 확정하지 않는다. */
    private static final long SHORT = 500_000;
    private static final long ROUNDING = 2_000;
    private static final Pattern ERROR = Pattern.compile("log\\|level=(?:0|8|16)\\|");
    /** 가린 오류의 로그는 정보 수준이라 문구로 찾는다. */
    private static final String CONCEALED = "] concealing ";
    private static final String NUMBER_GAP = "] Frame num gap ";
    /** 상세 로그가 켜져 있으면 패킷마다 남는다. */
    private static final String ALWAYS = "] nal_unit_type: ";

    private static final class Waiting {
        private final long pts;
        private final boolean key;
        private boolean decoded;
        private boolean decodedKey;
        private boolean error;
        private boolean gap;

        Waiting(long pts, boolean key) {
            this.pts = pts;
            this.key = key;
        }
    }

    private final ArrayDeque<Waiting> waiting = new ArrayDeque<>();
    private final List<Range> video = new ArrayList<>();
    private final List<Range> audio = new ArrayList<>();
    private final Set<MediaTrack> packetsSeen = EnumSet.noneOf(MediaTrack.class);
    private final Set<MediaTrack> framesSeen = EnumSet.noneOf(MediaTrack.class);
    /** 지금의 로그가 속한 영상 패킷. 음성의 로그이거나 넘기지 않은 패킷이면 null이다. */
    private Waiting logged;
    private Waiting latest;
    private boolean inVideoFrame;
    private boolean logSeen;
    private long framesWithLog;
    private long framesWithoutLog;
    private long unmatched;
    private long skipped;

    private long videoIndex;
    private Long firstKey;
    private boolean videoFaulty;
    private Long lastGood;
    private long openFrom = -1;
    private long openStart;

    /** 마지막으로 받은 음성 패킷의 번호. */
    private long audioIndex = -1;
    private boolean audioPending;
    private long audioStart;
    private long audioEnd;

    void packet(MediaTrack track, long pts, long duration, boolean key) {
        packetsSeen.add(track);
        endFrame();
        if (track == MediaTrack.AUDIO) {
            settleAudio(pts);
            audioIndex++;
            audioPending = true;
            audioStart = pts;
            audioEnd = pts + Math.min(Math.max(0, duration), MAX_AUDIO_PACKET);
            return;
        }
        settleVideo(false);
        latest = new Waiting(pts, key);
        waiting.add(latest);
    }

    /** 손상 표시가 붙어 병합에도 들어가지 않는 패킷. 뒤따르는 프레임은 세지 않는다. */
    void skip(MediaTrack track) {
        endFrame();
        skipped++;
        if (track == MediaTrack.VIDEO) {
            latest = null;
        }
    }

    /** @param line 프레임 뒤에 이어진 로그까지 담긴 한 줄 */
    void frame(MediaTrack track, Long pts, boolean key, String line) {
        framesSeen.add(track);
        endFrame();
        if (track == MediaTrack.AUDIO) {
            audioPending = false; // 음성에는 재정렬이 없어 바로 앞 패킷의 것이다
            return;
        }
        Waiting match = null;
        for (Waiting packet : waiting) {
            if (match == null && !packet.decoded && pts != null && packet.pts == pts) {
                match = packet;
            }
        }
        if (match == null) {
            unmatched++;
        } else {
            match.decoded = true;
            match.decodedKey = key;
        }
        inVideoFrame = true;
        logged = latest;
        more(line);
    }

    /** 앞 프레임의 로그가 다음 줄로 이어졌다. */
    void more(String line) {
        if (!inVideoFrame) {
            return;
        }
        logSeen |= line.contains(ALWAYS);
        if (logged != null) {
            logged.error |= line.contains(CONCEALED) || ERROR.matcher(line).find();
            logged.gap |= line.contains(NUMBER_GAP);
        }
    }

    private void endFrame() {
        if (inVideoFrame) {
            framesWithLog += logSeen ? 1 : 0;
            framesWithoutLog += logSeen ? 0 : 1;
        }
        inVideoFrame = false;
        logSeen = false;
        logged = null;
    }

    /** @param videoEndMicros 영상이 끝나는 시각. 복구되지 않은 손상은 여기까지다 */
    Result finish(long videoEndMicros) {
        endFrame();
        settleVideo(true);
        settleAudio(Long.MAX_VALUE);
        if (openFrom >= 0) {
            close(videoEndMicros);
        }
        // 재정렬로 밀린 마지막 프레임들은 패킷 없이 나와 로그가 없다
        if (framesWithoutLog > MAX_REORDER || framesWithoutLog > 0 && framesWithLog == 0) {
            throw new AnalysisException("디코더의 상세 로그가 없다: frames=" + framesWithoutLog);
        }
        if (unmatched > skipped) {
            throw new AnalysisException("패킷과 짝이 맞지 않는 프레임이 있다: frames=" + unmatched);
        }
        Set<MediaTrack> undecoded = EnumSet.copyOf(packetsSeen);
        undecoded.removeAll(framesSeen);
        return new Result(List.copyOf(video), List.copyOf(audio), undecoded, videoFaulty);
    }

    private void settleVideo(boolean end) {
        while (!waiting.isEmpty() && (end || waiting.peek().decoded || waiting.size() > MAX_REORDER)) {
            settle(waiting.poll());
        }
    }

    private void settle(Waiting packet) {
        boolean fault = !packet.decoded || packet.error || packet.gap;
        videoFaulty |= fault;
        boolean bad = fault || firstKey == null && !packet.key;
        if (packet.key && firstKey == null) {
            firstKey = packet.pts;
        }
        if (openFrom >= 0 && !bad && packet.key && packet.decodedKey) {
            close(packet.pts);
        } else if (openFrom < 0 && bad) {
            openFrom = videoIndex;
            boolean follows = packet.gap && lastGood != null && packet.pts - lastGood <= SHORT;
            openStart = follows ? Math.min(lastGood, packet.pts) : packet.pts;
        }
        if (openFrom < 0) {
            lastGood = lastGood == null ? packet.pts : Math.max(lastGood, packet.pts);
        } else {
            openStart = Math.min(openStart, packet.pts);
        }
        videoIndex++;
    }

    private void close(long end) {
        // 첫 키프레임 앞은 원래 재생할 수 없어 손상이 아니라 공백으로 센다
        long start = firstKey == null ? end : Math.min(Math.max(openStart, firstKey), end);
        video.add(new Range(openFrom, videoIndex, start, end));
        openFrom = -1;
    }

    private void settleAudio(long next) {
        if (audioPending) {
            // 시각이 밀리초로 반올림돼 있으면 길이와 다음 패킷이 조금 어긋난다
            long end = next - audioEnd <= ROUNDING ? Math.max(audioStart, next) : audioEnd;
            Range last = audio.isEmpty() ? null : audio.get(audio.size() - 1);
            if (last != null && last.to() == audioIndex && last.endMicros() == audioStart) {
                audio.set(audio.size() - 1, new Range(last.from(), audioIndex + 1, last.startMicros(), end));
            } else {
                audio.add(new Range(audioIndex, audioIndex + 1, audioStart, end));
            }
        }
        audioPending = false;
    }
}
