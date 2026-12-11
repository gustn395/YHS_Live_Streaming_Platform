package com.yhs.livestreaming.streaming.in.dto;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.streaming.app.MediaMtxAuthRequest;
import org.junit.jupiter.api.Test;

class MediaMtxAuthBodyTest {

    private final MediaMtxAuthBody body = new MediaMtxAuthBody("10.251.0.1", "yhs-backend", "password-value",
            "token-value", "publish", "live/0123456789abcdef0123456789abcdef", "3f2b8c1e-7a4d-4e5f-9b6a-1c2d3e4f5a6b");

    @Test
    void toRequestCopiesEveryJudgedField() {
        assertThat(body.toRequest()).isEqualTo(new MediaMtxAuthRequest("10.251.0.1", "yhs-backend", "password-value",
                "token-value", "publish", "live/0123456789abcdef0123456789abcdef",
                "3f2b8c1e-7a4d-4e5f-9b6a-1c2d3e4f5a6b"));
    }

    @Test
    void toStringMasksPasswordAndToken() {
        assertThat(body.toString()).doesNotContain("password-value").doesNotContain("token-value")
                .contains("action=publish");
    }
}
