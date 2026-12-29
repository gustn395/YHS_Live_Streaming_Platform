package com.yhs.livestreaming.recording.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** 판정한 공백 하나(RC-D042 (4)). */
@Entity
@Table(name = "recording_gaps")
public class RecordingGap {

    /** 빈 시간에 송출이 있었는지(RC-D041 (4)). */
    public enum GapKind {
        /** 송출이 없음을 확인했다. 유실이 아니다. */
        NOT_PUBLISHING,
        /** 송출이 이어진 것을 확인했다. */
        PUBLISHING,
        UNKNOWN
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Long id;

    @Column(name = "recording_id", nullable = false, updatable = false)
    private long recordingId;

    @Enumerated(EnumType.STRING)
    @Column(name = "track", nullable = false, updatable = false, length = 10)
    private MediaTrack track;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, updatable = false, length = 20)
    private GapKind kind;

    @Column(name = "started_at", nullable = false, updatable = false)
    private Instant startedAt;

    @Column(name = "ended_at", nullable = false, updatable = false)
    private Instant endedAt;

    protected RecordingGap() {
    }

    public RecordingGap(long recordingId, MediaTrack track, GapKind kind, Instant startedAt, Instant endedAt) {
        this.recordingId = recordingId;
        this.track = track;
        this.kind = kind;
        this.startedAt = startedAt;
        this.endedAt = endedAt;
    }

    public long getRecordingId() {
        return recordingId;
    }

    public MediaTrack getTrack() {
        return track;
    }

    public GapKind getKind() {
        return kind;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public Instant getEndedAt() {
        return endedAt;
    }
}
