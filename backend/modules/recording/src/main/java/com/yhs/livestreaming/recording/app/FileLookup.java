package com.yhs.livestreaming.recording.app;

import java.time.Instant;

/** 파일 하나의 조회 결과. 없는 것(MISSING)과 확인하지 못한 것(UNREADABLE)을 구분한다. 크기와 시각은 FOUND일 때만 뜻이 있다. */
public record FileLookup(Status status, long sizeBytes, Instant modifiedAt) {

    public enum Status {
        FOUND,
        /** 녹화 루트는 읽히는데 파일이 없다. */
        MISSING,
        /** 루트가 없음·권한 오류·입출력 오류. 있는지 없는지 모른다. */
        UNREADABLE,
        /** 심볼릭 링크이거나 일반 파일이 아니거나 실제 경로가 루트 밖이다. */
        REJECTED
    }

    public static FileLookup found(long sizeBytes, Instant modifiedAt) {
        return new FileLookup(Status.FOUND, sizeBytes, modifiedAt);
    }

    public static FileLookup missing() {
        return new FileLookup(Status.MISSING, 0, null);
    }

    public static FileLookup unreadable() {
        return new FileLookup(Status.UNREADABLE, 0, null);
    }

    public static FileLookup rejected() {
        return new FileLookup(Status.REJECTED, 0, null);
    }

    public boolean isFound() {
        return status == Status.FOUND;
    }
}
