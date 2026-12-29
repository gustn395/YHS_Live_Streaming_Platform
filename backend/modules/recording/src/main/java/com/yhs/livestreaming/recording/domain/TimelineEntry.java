package com.yhs.livestreaming.recording.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** 결과 영상의 한 구간이 실제 시각의 어디인지(RC-D023). 구간 안에서는 영상 위치와 실제 시각이 같은 속도로 흐른다. */
@Entity
@Table(name = "recording_timeline")
public class TimelineEntry {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Long id;

    @Column(name = "recording_id", nullable = false, updatable = false)
    private long recordingId;

    @Column(name = "sequence", nullable = false, updatable = false)
    private int sequence;

    @Column(name = "segment_id", nullable = false, updatable = false)
    private long segmentId;

    @Column(name = "video_start_ms", nullable = false, updatable = false)
    private long videoStartMs;

    /** 이 위치는 다음 구간에 속한다. */
    @Column(name = "video_end_ms", nullable = false, updatable = false)
    private long videoEndMs;

    /** {@code videoStartMs}의 실제 시각(UTC). */
    @Column(name = "started_at", nullable = false, updatable = false)
    private Instant startedAt;

    protected TimelineEntry() {
    }

    public TimelineEntry(long recordingId, int sequence, long segmentId, long videoStartMs, long videoEndMs,
                         Instant startedAt) {
        this.recordingId = recordingId;
        this.sequence = sequence;
        this.segmentId = segmentId;
        this.videoStartMs = videoStartMs;
        this.videoEndMs = videoEndMs;
        this.startedAt = startedAt;
    }

    public long getRecordingId() {
        return recordingId;
    }

    public int getSequence() {
        return sequence;
    }

    public long getSegmentId() {
        return segmentId;
    }

    public long getVideoStartMs() {
        return videoStartMs;
    }

    public long getVideoEndMs() {
        return videoEndMs;
    }

    public Instant getStartedAt() {
        return startedAt;
    }
}
