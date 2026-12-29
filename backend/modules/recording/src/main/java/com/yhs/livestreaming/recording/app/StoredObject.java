package com.yhs.livestreaming.recording.app;

/**
 * Storage에 있는 객체.
 *
 * @param etag 따옴표를 뺀 값
 */
public record StoredObject(long sizeBytes, String etag) {
}
