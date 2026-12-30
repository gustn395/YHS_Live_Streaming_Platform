package com.yhs.livestreaming.recording.app;

import java.time.Instant;

/**
 * 소유자에게 보이는 녹화 상태(RC-D083). 내부 상태와 사유가 늘면 이 값에 어떻게 보일지 함께 정한다.
 *
 * @param stopReason 녹화를 멈췄거나 허용하지 않은 이유. 없으면 null
 * @param holdReason {@code WITHHELD}일 때만 있다
 * @param expiresAt  {@code PUBLISHED}와 {@code EXPIRED}일 때만 있다
 */
public record OwnerRecording(long recordingId, long broadcastId, Status status, StopCode stopReason,
                             HoldCode holdReason, Instant expiresAt) {

    /** API 전용 상태. */
    public enum Status {
        RECORDING, PROCESSING, PUBLISHED, EXPIRED, WITHHELD, UNAVAILABLE, FAILED, DELETED
    }

    public enum StopCode {
        DURATION_LIMIT, SIZE_LIMIT, DISK_LOW, DISK_UNKNOWN, UNSUPPORTED_CODEC, STORAGE_LIMIT
    }

    public enum HoldCode {
        LOST, UNDETERMINED, UNSUPPORTED_TRACKS, BOUNDARY_UNKNOWN
    }
}
