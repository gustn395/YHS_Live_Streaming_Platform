package com.yhs.livestreaming.recording.domain;

import com.yhs.livestreaming.recording.domain.FileScan.Damage;
import com.yhs.livestreaming.recording.domain.PublishTimeline.Piece;
import com.yhs.livestreaming.recording.domain.RecordingGap.GapKind;
import com.yhs.livestreaming.recording.domain.TrackScan.Interval;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * 파일 검사와 송출 관찰로 공개를 보류할지 판정한다(RC-D041·RC-D042·RC-D047·RC-D048). 외부를 부르지 않는다.
 *
 * <p>파일 안의 빈 시간은 모름이다. 바이트가 늘었어도 다른 트랙의 것일 수 있어 송출을 확인한 증거가 아니다(RC-D041 (6)). 디코딩되지 않는 시간은 그
 * 트랙의 데이터가 왔던 것이므로 송출을 확인한 공백이고, 길이와 관계없이 누적에 더한다(RC-D089).
 */
public final class RecordingJudge {

    /**
     * 병합하기 전의 판정.
     *
     * @param hold            공개를 보류할 이유. 없으면 null
     * @param merged          병합할 파일. 영상이 없거나 모두 손상된 파일은 뺀다(RC-D021 (2), RC-D089 (3))
     * @param gaps            0.5초를 넘는 빈 시간과 모든 손상 시간. 송출이 없던 시간도 들어 있다
     * @param videoIntervalMs 공백으로 세지 않은 0.5초 초과 영상 간격의 합
     * @param shortAudioLossMs 0.5초 이하인 음성 공백의 합. 누적 판정에 들어간다
     * @param audioObserved   음성 유무를 송출 관찰로도 확인했는지(RC-D047 (5))
     */
    public record Judgement(HoldReason hold, List<ScannedFile> merged, List<RecordingGap> gaps, long videoIntervalMs, long shortAudioLossMs,
                            boolean audioObserved) {
    }

    private static final long SECOND = 1_000_000;
    /** 아래 기준은 공개 뒤 늦은 파일의 판정({@link LateLoss})도 함께 쓴다. */
    static final long MAX_GAP = 5 * SECOND;
    static final long MAX_TOTAL = 30 * SECOND;
    /** 정지 화면을 고려한 파일 안 영상 간격의 기준(RC-D047 (1)). */
    static final long STILL_SCREEN = 2 * SECOND;
    static final long MAX_OVERLAP = 2 * SECOND;

    private final long recordingId;
    private final List<ScannedFile> files;
    private final PublishTimeline published;
    private final Instant stopRequestedAt;
    /** 이 시각부터의 빈 시간은 세지 않는다. */
    private final long countedUntil;
    private final boolean anyAudio;
    private long videoIntervals;
    private long shortAudioLoss;

    private RecordingJudge(long recordingId, List<ScannedFile> files, List<PublishObservation> observations,
                           Instant stopRequestedAt) {
        this.recordingId = recordingId;
        this.files = files;
        this.published = new PublishTimeline(observations, files);
        this.stopRequestedAt = stopRequestedAt;
        // 병합 대상은 모두 중지 전에 등록됐다. 중지 뒤에 시작한 것으로 보이면 두 시계가 어긋난 것이라 파일 안의 공백을 빼지 않는다(RC-D035)
        this.countedUntil = stopRequestedAt == null
                || files.get(files.size() - 1).start() > PublishTimeline.micros(stopRequestedAt)
                ? Long.MAX_VALUE : PublishTimeline.micros(stopRequestedAt);
        this.anyAudio = published.anyAudio() || files.stream().anyMatch(file -> !file.scan().audio().isEmpty());
    }

    /**
     * @param files           병합 대상을 시작 순서대로. 하나 이상이다
     * @param observations    관찰한 순서대로
     * @param stopRequestedAt 정책에 따라 녹화를 멈췄으면 그 시각. 그 뒤의 시간은 유실이 아니다
     */
    public static Judgement judge(long recordingId, List<ScannedFile> files,
                                  List<PublishObservation> observations, Instant stopRequestedAt) {
        return new RecordingJudge(recordingId, files, observations, stopRequestedAt).judge();
    }

    private Judgement judge() {
        List<ScannedFile> merged = files.stream()
                .filter(file -> !file.scan().video().isEmpty() && !file.scan().isVideoLost()).toList();
        List<RecordingGap> gaps = new ArrayList<>();
        HoldReason byGaps = worse(judgeTrack(MediaTrack.VIDEO, gaps),
                anyAudio ? judgeTrack(MediaTrack.AUDIO, gaps) : null);
        boolean lost = files.stream().anyMatch(file -> file.scan().damage() == Damage.BROKEN)
                || merged.isEmpty() && files.stream().anyMatch(file -> file.scan().isVideoLost());
        HoldReason hold = lost ? HoldReason.LOST : byGaps;
        if (hold != HoldReason.LOST) {
            if (!isMergeable(merged)) {
                hold = HoldReason.UNSUPPORTED_TRACKS;
            } else if (merged.isEmpty() || isClockSuspicious()) {
                hold = HoldReason.UNDETERMINED;
            }
        }
        boolean observed = files.stream().allMatch(file -> published.audioOf(file) != null);
        return new Judgement(hold, merged, gaps, videoIntervals / 1_000, shortAudioLoss / 1_000,
                observed);
    }

    private static HoldReason worse(HoldReason a, HoldReason b) {
        return a == HoldReason.LOST || b == null ? a : b == HoldReason.LOST || a == null ? b : a;
    }

    private static boolean isMergeable(List<ScannedFile> merged) {
        return merged.stream().map(file -> file.scan().tracks()).distinct().count() <= 1
                && merged.stream().allMatch(file -> file.scan().tracks().stream()
                        .allMatch(track -> track.kind() != null
                                && (track.kind() != MediaTrack.VIDEO || track.codec().equals("h264")))
                && file.scan().tracks().stream().filter(track -> track.kind() == MediaTrack.VIDEO).count() == 1
                && file.scan().tracks().stream().filter(track -> track.kind() == MediaTrack.AUDIO).count() <= 1);
    }

    /** 시계가 뒤로 갔을 수 있으면 시각을 보정하지 않는다(RC-D041 (8)). */
    private boolean isClockSuspicious() {
        for (int i = 1; i < files.size(); i++) {
            ScannedFile before = files.get(i - 1);
            ScannedFile file = files.get(i);
            if (before.end() - file.start() > MAX_OVERLAP || file.modifiedAt().isBefore(before.modifiedAt())) {
                return true;
            }
        }
        return false;
    }

    private HoldReason judgeTrack(MediaTrack track, List<RecordingGap> gaps) {
        List<Interval> covered = new ArrayList<>();
        List<Interval> damaged = new ArrayList<>();
        long shortLoss = 0;
        for (ScannedFile file : files) {
            TrackScan scan = track == MediaTrack.VIDEO ? file.scan().video() : file.scan().audio();
            shortLoss += unplacedOf(file, scan);
            List<Interval> filled = coveredBy(file, track, scan);
            List<Interval> damage = damageOf(file, track, filled);
            covered.addAll(LateLoss.subtract(filled, damage));
            damaged.addAll(damage);
        }
        shortAudioLoss += track == MediaTrack.AUDIO ? shortLoss : 0;

        long lastEnd = files.stream().mapToLong(ScannedFile::end).max().orElseThrow();
        long start = files.get(0).start();
        long end = lastEnd;
        if (!published.isEmpty()) {
            start = Math.min(start, published.start());
            end = Math.max(end, stopRequestedAt == null ? published.end()
                    : Math.min(published.end(), PublishTimeline.micros(stopRequestedAt)));
        }
        if (countedUntil < end) {
            covered.add(new Interval(countedUntil, end));
        }
        covered.sort((a, b) -> Long.compare(a.start(), b.start()));
        List<Piece> pieces = new ArrayList<>();
        long at = start;
        for (Interval range : covered) {
            if (range.start() > at) {
                pieces.addAll(classify(track, at, range.start(), damaged));
            }
            at = Math.max(at, range.end());
        }
        if (end > at) {
            pieces.addAll(classify(track, at, end, damaged));
        }
        // 마지막 파일 뒤의 무송출은 송출이 끝난 뒤의 시간이다. 그 앞의 무송출은 재판정의 근거로 남긴다(RC-D042 (4))
        while (!pieces.isEmpty() && pieces.get(pieces.size() - 1).kind() == GapKind.NOT_PUBLISHING
                && pieces.get(pieces.size() - 1).start() >= lastEnd) {
            pieces.remove(pieces.size() - 1);
        }
        return decide(track, pieces, shortLoss, gaps);
    }

    /** 그 파일에서 결과에 넣지 않는 손상 시간. 영상이 모두 손상된 파일은 정상 음성도 함께 빠진다(RC-D089 (3)). */
    private List<Interval> damageOf(ScannedFile file, MediaTrack track, List<Interval> filled) {
        List<Interval> damage = new ArrayList<>();
        for (Interval range : file.scan().damageOf(track)) {
            damage.add(new Interval(file.start() + range.start(), file.start() + range.end()));
        }
        if (track == MediaTrack.AUDIO && file.scan().isVideoLost() && !file.scan().audio().isEmpty()) {
            damage.addAll(filled);
        }
        return damage;
    }

    /** 위치를 적지 않은 짧은 공백. 모두 중지 뒤의 것임이 분명할 때만 뺀다. */
    private long unplacedOf(ScannedFile file, TrackScan scan) {
        return file.start() + scan.unplacedFrom() >= countedUntil ? 0 : scan.unplacedMicros();
    }

    /** 그 파일이 이 트랙으로 채운 시간. */
    private List<Interval> coveredBy(ScannedFile file, MediaTrack track, TrackScan scan) {
        if (scan.isEmpty()) {
            // 음성이 없던 연결이거나 근거가 없으면 유실이 아니다. 섞인 구성은 따로 보류한다
            return track == MediaTrack.AUDIO && !hadAudio(file) ? List.of(new Interval(file.start(), file.end()))
                    : List.of();
        }
        List<Interval> covered = new ArrayList<>();
        long from = scan.firstMicros();
        for (Interval interval : holesOf(file, track, scan)) {
            if (isGap(file, track, interval)) {
                covered.add(new Interval(file.start() + from, file.start() + interval.start()));
                from = interval.end();
            } else {
                videoIntervals += track == MediaTrack.VIDEO ? interval.length() : 0;
            }
        }
        if (scan.endMicros() > from) {
            covered.add(new Interval(file.start() + from, file.start() + Math.max(scan.endMicros(), from)));
        }
        // 깨진 채 끝난 영상 뒤에 남은 시간은 정상 화면이 이어진 것이 아니라 손상에 이어진 공백이다
        if (track == MediaTrack.VIDEO && from < file.scan().endMicros() && !file.scan().endsDamaged()) {
            covered.add(new Interval(file.start() + from, file.end()));
        }
        return covered;
    }

    /** 덮지 못했을 수 있는 시간을 순서대로. 음성은 짧은 공백도 넣어, 다른 파일이 메웠는지 실제 시각으로 가린다(RC-D041 (2)). */
    private static List<Interval> holesOf(ScannedFile file, MediaTrack track, TrackScan scan) {
        if (track == MediaTrack.VIDEO || scan.shortLosses().isEmpty()) {
            return withEnd(file, scan);
        }
        List<Interval> holes = new ArrayList<>(withEnd(file, scan));
        holes.addAll(scan.shortLosses());
        holes.sort((a, b) -> Long.compare(a.start(), b.start()));
        return holes;
    }

    /** 파일이 끝나기 전에 트랙이 먼저 끝났으면 그 사이도 간격이다. */
    private static List<Interval> withEnd(ScannedFile file, TrackScan scan) {
        if (file.scan().endMicros() - scan.endMicros() <= TrackScanner.SHORT) {
            return scan.intervals();
        }
        List<Interval> all = new ArrayList<>(scan.intervals());
        all.add(new Interval(scan.endMicros(), file.scan().endMicros()));
        return all;
    }

    private boolean isGap(ScannedFile file, MediaTrack track, Interval interval) {
        if (track == MediaTrack.AUDIO) {
            return true;
        }
        TrackScan audio = file.scan().audio();
        boolean still = audio.isEmpty() ? !anyAudio : isContinuous(file, audio, interval);
        boolean cut = file.scan().damage() != Damage.NONE && interval.end() == file.scan().endMicros()
                || file.scan().videoDamage().stream()
                        .anyMatch(damage -> damage.start() <= interval.end() && interval.start() <= damage.end());
        return interval.length() > (still && !cut ? STILL_SCREEN : TrackScanner.SHORT);
    }

    /** 그 간격에 걸친 0.5초 넘는 음성 공백이 없는지. 음성이 늦게 시작하거나 먼저 끝난 시간도 공백이다(RC-D047 (2)). */
    private static boolean isContinuous(ScannedFile file, TrackScan audio, Interval interval) {
        Interval before = new Interval(0, audio.firstMicros());
        return !(before.length() > TrackScanner.SHORT && interval.overlaps(before))
                && withEnd(file, audio).stream().noneMatch(interval::overlaps);
    }

    private boolean hadAudio(ScannedFile file) {
        return Boolean.TRUE.equals(published.audioOf(file));
    }

    /** 손상, 파일이 있는 시간, 없는 시간을 나눠 판정한다. */
    private List<Piece> classify(MediaTrack track, long start, long end, List<Interval> damaged) {
        List<Piece> pieces = new ArrayList<>();
        List<Interval> whole = List.of(new Interval(start, end));
        List<Interval> others = LateLoss.subtract(whole, damaged);
        others.forEach(range -> pieces.addAll(classify(track, range.start(), range.end())));
        LateLoss.subtract(whole, others)
                .forEach(range -> pieces.add(new Piece(GapKind.PUBLISHING, range.start(), range.end(), true)));
        pieces.sort((a, b) -> Long.compare(a.start(), b.start()));
        return pieces;
    }

    private List<Piece> classify(MediaTrack track, long start, long end) {
        List<Piece> pieces = new ArrayList<>();
        long at = start;
        for (ScannedFile file : files) {
            long from = Math.max(at, file.start());
            long to = Math.min(end, file.end());
            if (to <= from) {
                continue;
            }
            if (from > at) {
                pieces.addAll(published.split(at, from));
            }
            boolean lost = track == MediaTrack.AUDIO && file.scan().audio().isEmpty() && hadAudio(file);
            pieces.add(new Piece(lost ? GapKind.PUBLISHING : GapKind.UNKNOWN, from, to));
            at = to;
        }
        if (end > at) {
            pieces.addAll(published.split(at, end));
        }
        return pieces;
    }

    private HoldReason decide(MediaTrack track, List<Piece> pieces, long shortLoss, List<RecordingGap> gaps) {
        long publishing = 0;
        long unknown = shortLoss;
        HoldReason hold = null;
        for (int i = 0; i < pieces.size(); ) {
            int next = i;
            long runPublished = 0;
            long runUnknown = 0;
            long runDamaged = 0;
            while (next < pieces.size() && pieces.get(next).kind() != GapKind.NOT_PUBLISHING
                    && (next == i || pieces.get(next).start() == pieces.get(next - 1).end())) {
                Piece piece = pieces.get(next++);
                runPublished += piece.kind() == GapKind.PUBLISHING ? piece.length() : 0;
                runUnknown += piece.kind() == GapKind.UNKNOWN ? piece.length() : 0;
                runDamaged += piece.damaged() ? piece.length() : 0;
            }
            if (next == i) {
                record(track, pieces.subList(i, ++next), gaps);
            } else if (runPublished + runUnknown > TrackScanner.SHORT) {
                record(track, pieces.subList(i, next), gaps);
                publishing += runPublished;
                unknown += runUnknown;
                hold = worse(hold, exceeds(runPublished, runUnknown, MAX_GAP));
            } else {
                // 짧아도 손상은 모두 센다. 나머지는 음성만 세고 어느 쪽인지 확인하지 않는다
                record(track, pieces.subList(i, next).stream().filter(Piece::damaged).toList(), gaps);
                publishing += runDamaged;
                if (track == MediaTrack.AUDIO) {
                    unknown += runPublished + runUnknown - runDamaged;
                    shortAudioLoss += runPublished + runUnknown;
                }
            }
            i = next;
        }
        return worse(hold, exceeds(publishing, unknown, MAX_TOTAL));
    }

    private static HoldReason exceeds(long published, long unknown, long limit) {
        return published > limit ? HoldReason.LOST : published + unknown > limit ? HoldReason.UNDETERMINED : null;
    }

    private void record(MediaTrack track, List<Piece> pieces, List<RecordingGap> gaps) {
        for (int i = 0; i < pieces.size(); i++) {
            Piece piece = pieces.get(i);
            while (i + 1 < pieces.size() && pieces.get(i + 1).kind() == piece.kind()
                    && pieces.get(i + 1).start() == piece.end()) {
                piece = new Piece(piece.kind(), piece.start(), pieces.get(++i).end());
            }
            if (piece.kind() != GapKind.NOT_PUBLISHING || piece.length() > TrackScanner.SHORT) {
                gaps.add(new RecordingGap(recordingId, track, piece.kind(), instant(piece.start()), instant(piece.end())));
            }
        }
    }

    private static Instant instant(long micros) {
        return Instant.EPOCH.plus(micros, ChronoUnit.MICROS);
    }
}
