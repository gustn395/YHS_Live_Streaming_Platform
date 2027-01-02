package com.yhs.livestreaming.recording.domain;

import com.yhs.livestreaming.recording.domain.PublishObservation.ObservationEnd;
import com.yhs.livestreaming.recording.domain.PublishObservation.Reception;
import com.yhs.livestreaming.recording.domain.RecordingGap.GapKind;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * 송출 관찰로 빈 시간을 무송출 확인·송출 확인·모름으로 나눈다(RC-D041 (4)·(5), RC-D048). 확인한 창만 만들고 창 밖은 모름이다. 시각은 epoch
 * 마이크로초다.
 */
class PublishTimeline {

    private static final long END_CONFIRM = 30_000_000;
    private static final long MAX_INTERVAL = PublishObservation.MAX_INTERVAL.toNanos() / 1_000;

    /** @param damaged 디코딩되지 않아 빠진 시간인지 */
    record Piece(GapKind kind, long start, long end, boolean damaged) {

        Piece(GapKind kind, long start, long end) {
            this(kind, start, end, false);
        }

        long length() {
            return end - start;
        }
    }

    /** 한 연결의 이어진 행들. */
    private record Connection(List<PublishObservation> rows, int next) {
        PublishObservation first() {
            return rows.get(0);
        }

        PublishObservation last() {
            return rows.get(rows.size() - 1);
        }

        long availableAt() {
            return micros(first().getAvailableAt());
        }

        boolean audio() {
            return rows.stream().anyMatch(PublishObservation::isAudio);
        }
    }

    private final List<PublishObservation> rows;
    private final List<Connection> connections = new ArrayList<>();
    private final List<Piece> windows = new ArrayList<>();
    private long end = Long.MIN_VALUE;

    /** @param rows 관찰한 순서대로 */
    PublishTimeline(List<PublishObservation> rows, List<ScannedFile> files) {
        this.rows = rows;
        for (int i = 0; i < rows.size(); ) {
            int next = i + 1;
            while (next < rows.size() && isSameConnection(rows.get(i), rows.get(next))) {
                next++;
            }
            if (rows.get(i).getReception() != Reception.ABSENT) {
                connections.add(new Connection(rows.subList(i, next), next));
            }
            i = next;
        }
        for (Connection connection : connections) {
            addPublishing(connection);
            addEnd(connection, files);
        }
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).getReception() == Reception.ABSENT) {
                addAbsence(i);
            }
        }
    }

    private static boolean isSameConnection(PublishObservation a, PublishObservation b) {
        return a.getReception() != Reception.ABSENT && b.getReception() != Reception.ABSENT
                && a.getConnectionId().equals(b.getConnectionId()) && a.getAvailableAt().equals(b.getAvailableAt());
    }

    /** 앞뒤 구간에서도 늘어난 구간만 송출 확인이다(RC-D048 (3)). */
    private void addPublishing(Connection connection) {
        for (PublishObservation row : connection.rows()) {
            if (row.getReception() == Reception.RECEIVING) {
                add(GapKind.PUBLISHING, micros(row.getFirstIntervalEnd()), micros(row.getLastIntervalStart()));
            }
        }
    }

    private void addEnd(Connection connection, List<ScannedFile> files) {
        PublishObservation last = connection.last();
        long observedEnd = micros(last.getEndedAt());
        Long confirmed = last.getEndConfirmedAt() == null ? null : micros(last.getEndConfirmedAt());
        if (connection.next() < rows.size()) {
            PublishObservation next = rows.get(connection.next());
            // 한 경로에 연결은 하나다. 다음 연결이 시작했거나 송출 없음을 봤으면 이 연결은 끝나 있었다
            long gone = micros(next.getReception() == Reception.ABSENT ? next.getStartedAt() : next.getAvailableAt());
            confirmed = confirmed == null ? gone : Math.min(confirmed, gone);
        }
        end = Math.max(end, confirmed == null ? observedEnd : confirmed);
        if (confirmed == null) {
            return;
        }
        Long fileEnd = files.stream().filter(file -> connectionOf(file) == connection).map(ScannedFile::end)
                .max(Long::compare).orElse(null);
        Long lastIncrease = lastIncreaseOf(connection, confirmed);
        long publishingEnd;
        if (lastIncrease != null) {
            publishingEnd = fileEnd == null ? lastIncrease : Math.max(lastIncrease, fileEnd);
        } else if (fileEnd != null && confirmed <= fileEnd + END_CONFIRM
                && split(fileEnd, confirmed).stream().noneMatch(piece -> piece.kind() == GapKind.PUBLISHING)) {
            publishingEnd = fileEnd;
        } else {
            publishingEnd = confirmed;
        }
        add(GapKind.NOT_PUBLISHING, publishingEnd, confirmed);
    }

    /**
     * 마지막으로 관찰된 수신 증가가 일어난 범위의 하한(RC-D048 (1)·(2)·(7)). 종료로 추정할 수 없으면 null이다. 상한과의 간격이 15초
     * 이하인 것은 RECEIVING의 조건이다.
     */
    private static Long lastIncreaseOf(Connection connection, long confirmed) {
        List<PublishObservation> rows = connection.rows();
        if (rows.size() < 2) {
            return null;
        }
        PublishObservation last = connection.last();
        PublishObservation before = rows.get(rows.size() - 2);
        boolean confirmedByListing = last.getEndReason() == ObservationEnd.GONE
                || last.getEndReason() == ObservationEnd.REPLACED;
        return confirmedByListing && last.getReception() == Reception.STALLED
                && before.getReception() == Reception.RECEIVING && before.getEndReason() == ObservationEnd.CONTINUED
                && confirmed - micros(last.getEndedAt()) <= MAX_INTERVAL
                ? micros(before.getLastIntervalStart()) : null;
    }

    private void addAbsence(int index) {
        PublishObservation row = rows.get(index);
        long until = micros(row.getEndedAt());
        if (row.getEndReason() == ObservationEnd.CONTINUED && index + 1 < rows.size()) {
            until = Math.max(until, micros(rows.get(index + 1).getAvailableAt()));
        }
        add(GapKind.NOT_PUBLISHING, micros(row.getStartedAt()), until);
    }

    private void add(GapKind kind, long start, long end) {
        if (end > start) {
            windows.add(new Piece(kind, start, end));
        }
    }

    /**
     * 파일이 없는 시간을 나눈다. 시작이 관찰한 두 시점 사이에 걸치면 그 구간의 증가는 파일에 담긴 송출일 수 있어 모름이다. 관찰 시점을 모두 저장하지
     * 않으므로 구간의 최대 길이 15초를 뺀다.
     */
    List<Piece> split(long start, long end) {
        List<Piece> known = new ArrayList<>();
        for (Piece window : windows) {
            long from = Math.max(window.start(), window.kind() == GapKind.PUBLISHING ? start + MAX_INTERVAL : start);
            long to = Math.min(window.end(), end);
            if (to > from) {
                known.add(new Piece(window.kind(), from, to));
            }
        }
        known.sort((a, b) -> Long.compare(a.start(), b.start()));
        List<Piece> pieces = new ArrayList<>();
        long at = start;
        for (Piece piece : known) {
            if (piece.start() > at) {
                pieces.add(new Piece(GapKind.UNKNOWN, at, piece.start()));
            }
            if (piece.end() > at) {
                long from = Math.max(at, piece.start());
                Piece before = pieces.isEmpty() ? null : pieces.get(pieces.size() - 1);
                if (before != null && before.kind() == piece.kind() && before.end() == from) {
                    from = pieces.remove(pieces.size() - 1).start();
                }
                pieces.add(new Piece(piece.kind(), from, piece.end()));
                at = piece.end();
            }
        }
        if (at < end) {
            pieces.add(new Piece(GapKind.UNKNOWN, at, end));
        }
        return pieces;
    }

    /** 파일이 시작할 때의 연결. 관찰하지 못했으면 null이다. */
    private Connection connectionOf(ScannedFile file) {
        Connection found = null;
        for (Connection connection : connections) {
            if (connection.availableAt() <= file.start() + 1_000) {
                found = connection;
            }
        }
        return found;
    }

    /** @return 그 파일의 연결에 음성이 있었는지. 연결을 관찰하지 못했으면 null */
    Boolean audioOf(ScannedFile file) {
        Connection connection = connectionOf(file);
        return connection == null ? null : connection.audio();
    }

    boolean anyAudio() {
        return connections.stream().anyMatch(Connection::audio);
    }

    boolean isEmpty() {
        return connections.isEmpty();
    }

    long start() {
        return connections.get(0).availableAt();
    }

    /** 송출이 끝났음을 확인했거나 마지막으로 본 시각. */
    long end() {
        return end;
    }

    static long micros(Instant instant) {
        return ChronoUnit.MICROS.between(Instant.EPOCH, instant);
    }
}
