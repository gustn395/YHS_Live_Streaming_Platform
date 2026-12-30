package com.yhs.livestreaming.recording.app;

import java.time.Instant;

/** 발급한 서명 URL과 그 만료 시각. URL을 가진 사람은 누구나 영상을 볼 수 있으므로 문자열로 바꿀 때 가린다. */
public record PlaybackUrl(String url, Instant expiresAt) {

    @Override
    public String toString() {
        return "PlaybackUrl[url=***, expiresAt=" + expiresAt + "]";
    }
}
