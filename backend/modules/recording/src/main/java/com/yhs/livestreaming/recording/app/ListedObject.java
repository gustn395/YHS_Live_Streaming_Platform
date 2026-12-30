package com.yhs.livestreaming.recording.app;

import java.time.Instant;

/** 목록에서 본 객체. */
public record ListedObject(String key, StoredObject object, Instant modifiedAt) {
}
