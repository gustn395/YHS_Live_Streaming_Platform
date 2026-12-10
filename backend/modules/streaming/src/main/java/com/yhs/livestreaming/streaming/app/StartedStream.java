package com.yhs.livestreaming.streaming.app;

import java.time.Instant;
import java.util.UUID;

/** 송출 준비 결과(ST-D020 (1)). 자격증명 원문은 응답 본문에만 둔다. {@link #toString()}은 원문을 가린다. */
public record StartedStream(long broadcastId, UUID streamSessionId, String publishUrl, String publishCredential,
                            Instant credentialExpiresAt) {

    @Override
    public String toString() {
        return "StartedStream[broadcastId=" + broadcastId + ", streamSessionId=" + streamSessionId + ", publishUrl="
                + publishUrl + ", publishCredential=***, credentialExpiresAt=" + credentialExpiresAt + "]";
    }
}
