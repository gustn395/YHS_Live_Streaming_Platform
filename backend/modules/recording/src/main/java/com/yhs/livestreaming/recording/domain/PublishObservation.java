package com.yhs.livestreaming.recording.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/**
 * 연결과 수신 상태가 같은 채로 이어서 본 기간(RC-D040 (2)·RC-D048 (10)). 송출이 없음을 확인한 기간도 한 행이다. 확인할 때마다 끝만 늘어나고, 상태가 바뀔 때만 새 행이 된다. 그래서
 * 행이 적으면서도 중간의 정체와 재개가 남는다. 시각은 모두 MediaMTX 시계다.
 */
@Entity
@Table(name = "recording_observations")
public class PublishObservation {

    /**
     * 한 번의 목록 조회에서 본 송출 연결.
     *
     * @param availableAt 그 연결의 송출이 시작된 시각(MediaMTX 시계)
     * @param observedAt  조회 응답의 시각(MediaMTX 시계, 초 단위)
     */
    public record Sighting(String connectionId, Instant availableAt, boolean audio, long inboundBytes, Instant observedAt) {
    }

    /** 이어진 두 관찰 사이의 수신 상태(RC-D048). */
    public enum Reception {
        /** 송출이 없음을 확인했다. */
        ABSENT,
        /** 한 번만 봤다. 비교할 앞 값이 없다. */
        SINGLE,
        /** 확인할 때마다 수신량이 늘었다. 그 사이의 짧은 정체까지 없었다는 뜻은 아니다. */
        RECEIVING,
        /** 수신량이 늘지 않았다. 송출 종료를 뜻하지 않는다. */
        STALLED,
        /** 관찰 간격이 길거나 누적값이 줄어 가릴 수 없다. */
        UNCLEAR
    }

    /** 관찰한 기간이 끝난 이유. */
    public enum ObservationEnd {
        /** 수신 상태만 바뀌었다. 같은 연결의 다음 행으로 바로 이어진다. */
        CONTINUED,
        /** 오래 보지 못했다. 그 사이에 무슨 일이 있었는지 모른다. */
        UNOBSERVED,
        /** 연결이 사라진 것을 확인했다. */
        GONE,
        /** 다른 연결로 바뀐 것을 확인했다. */
        REPLACED,
        /** 마지막으로 본 뒤 MediaMTX가 다시 시작했다. 수신량으로 종료 시점을 추정할 수 없다. */
        RESTARTED
    }

    /** 이보다 긴 간격은 수신 상태를 가리지 않는다. 관찰 주기 10초에 조회 지연의 여유를 더한 값이다. */
    public static final Duration MAX_INTERVAL = Duration.ofSeconds(15);
    /** 이보다 오래 보지 못했으면 이어진 관찰이 아니다. */
    static final Duration MAX_UNOBSERVED = Duration.ofSeconds(30);

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Long id;

    @Column(name = "recording_id", nullable = false, updatable = false)
    private long recordingId;

    @Column(name = "connection_id", updatable = false, length = 64)
    private String connectionId;

    @Column(name = "available_at", updatable = false)
    private Instant availableAt;

    @Column(name = "audio", nullable = false)
    private boolean audio;

    @Enumerated(EnumType.STRING)
    @Column(name = "reception", nullable = false, length = 20)
    private Reception reception;

    @Column(name = "started_at", nullable = false, updatable = false)
    private Instant startedAt;

    @Column(name = "first_interval_end")
    private Instant firstIntervalEnd;

    @Column(name = "last_interval_start")
    private Instant lastIntervalStart;

    @Column(name = "ended_at", nullable = false)
    private Instant endedAt;

    @Column(name = "inbound_bytes", nullable = false)
    private long inboundBytes;

    @Enumerated(EnumType.STRING)
    @Column(name = "end_reason", length = 20)
    private ObservationEnd endReason;

    @Column(name = "end_confirmed_at")
    private Instant endConfirmedAt;

    protected PublishObservation() {
    }

    public static PublishObservation first(long recordingId, Sighting sighting) {
        PublishObservation row = new PublishObservation();
        row.recordingId = recordingId;
        row.connectionId = sighting.connectionId();
        row.availableAt = sighting.availableAt();
        row.audio = sighting.audio();
        row.reception = Reception.SINGLE;
        row.startedAt = sighting.observedAt();
        row.endedAt = sighting.observedAt();
        row.inboundBytes = sighting.inboundBytes();
        return row;
    }

    /** 송출이 없음을 확인한 기간의 시작. */
    public static PublishObservation absent(long recordingId, Instant confirmedAt) {
        PublishObservation row = new PublishObservation();
        row.recordingId = recordingId;
        row.reception = Reception.ABSENT;
        row.startedAt = confirmedAt;
        row.endedAt = confirmedAt;
        return row;
    }

    /** 송출이 없음을 다시 확인했다. 오래 보지 못했으면 새로 시작한 행을 돌려준다. */
    public Optional<PublishObservation> stillAbsent(Instant confirmedAt) {
        if (isUnobserved(confirmedAt)) {
            endReason = ObservationEnd.UNOBSERVED;
            return Optional.of(absent(recordingId, confirmedAt));
        }
        endedAt = confirmedAt;
        return Optional.empty();
    }

    /**
     * 다음 확인을 반영한다.
     *
     * @param mediaStartedAt MediaMTX가 시작한 시각. 마지막으로 본 뒤면 재시작이다
     * @return 이 행을 끝내고 새로 시작한 행. 이 행이 이어지면 비어 있다
     */
    public Optional<PublishObservation> next(Sighting sighting, Instant mediaStartedAt) {
        Instant now = sighting.observedAt();
        if (reception == Reception.ABSENT) {
            endReason = isUnobserved(now) ? ObservationEnd.UNOBSERVED : ObservationEnd.CONTINUED;
            return Optional.of(first(recordingId, sighting));
        }
        if (!connectionId.equals(sighting.connectionId()) || !isSameInstant(availableAt, sighting.availableAt())) {
            endReason = mediaStartedAt.isAfter(endedAt) ? ObservationEnd.RESTARTED : ObservationEnd.REPLACED;
            endConfirmedAt = now;
            return Optional.of(first(recordingId, sighting));
        }
        if (now.equals(endedAt)) {
            return Optional.empty();
        }
        if (isUnobserved(now)) {
            endReason = ObservationEnd.UNOBSERVED;
            PublishObservation next = first(recordingId, sighting);
            next.audio |= audio;
            return Optional.of(next);
        }
        Reception observed = receptionOf(Duration.between(endedAt, now), sighting.inboundBytes());
        if (reception == Reception.SINGLE || reception == observed) {
            extend(observed, sighting);
            return Optional.empty();
        }
        endReason = ObservationEnd.CONTINUED;
        PublishObservation next = first(recordingId, sighting);
        next.startedAt = endedAt;
        next.endedAt = endedAt;
        next.audio |= audio;
        next.extend(observed, sighting);
        return Optional.of(next);
    }

    private boolean isUnobserved(Instant now) {
        Duration interval = Duration.between(endedAt, now);
        return interval.isNegative() || interval.compareTo(MAX_UNOBSERVED) > 0;
    }

    private Reception receptionOf(Duration interval, long bytes) {
        if (interval.compareTo(MAX_INTERVAL) > 0 || bytes < inboundBytes) {
            return Reception.UNCLEAR;
        }
        return bytes > inboundBytes ? Reception.RECEIVING : Reception.STALLED;
    }

    private void extend(Reception observed, Sighting sighting) {
        reception = observed;
        if (firstIntervalEnd == null) {
            firstIntervalEnd = sighting.observedAt();
        }
        lastIntervalStart = endedAt;
        endedAt = sighting.observedAt();
        inboundBytes = sighting.inboundBytes();
        audio |= sighting.audio();
    }

    /**
     * 연결이 사라진 것을 확인했다.
     *
     * @param mediaStartedAt MediaMTX가 시작한 시각. 마지막으로 본 뒤면 재시작이다
     */
    public void disappear(Instant confirmedAt, Instant mediaStartedAt) {
        endReason = mediaStartedAt.isAfter(endedAt) ? ObservationEnd.RESTARTED : ObservationEnd.GONE;
        endConfirmedAt = confirmedAt;
    }

    /** DB는 마이크로초까지만 저장한다. */
    private static boolean isSameInstant(Instant stored, Instant seen) {
        return Math.abs(Duration.between(stored, seen).toNanos()) < 1_000;
    }

    public boolean isOpen() {
        return endReason == null;
    }

    public Long getId() {
        return id;
    }

    public long getRecordingId() {
        return recordingId;
    }

    public String getConnectionId() {
        return connectionId;
    }

    public Instant getAvailableAt() {
        return availableAt;
    }

    public boolean isAudio() {
        return audio;
    }

    public Reception getReception() {
        return reception;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public Instant getFirstIntervalEnd() {
        return firstIntervalEnd;
    }

    public Instant getLastIntervalStart() {
        return lastIntervalStart;
    }

    public Instant getEndedAt() {
        return endedAt;
    }

    public long getInboundBytes() {
        return inboundBytes;
    }

    public ObservationEnd getEndReason() {
        return endReason;
    }

    public Instant getEndConfirmedAt() {
        return endConfirmedAt;
    }
}
