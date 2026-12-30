package com.yhs.livestreaming.recording.in.dto;

import com.yhs.livestreaming.recording.app.PlaybackUrl;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;

/** 재생 URL(RC-D082). URL을 가진 사람은 누구나 영상을 볼 수 있으므로 문자열로 바꿀 때 가린다. */
@Schema(description = "재생 URL")
public record RecordingPlaybackResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "영상의 서명 URL. 만료 전까지 Range 요청으로 재생할 수 있다") String url,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "URL의 만료 시각(최대 1시간 뒤이고 다시보기 만료를 넘지 않는다). 이어서 보려면 새로 발급받는다") Instant expiresAt) {

    public static RecordingPlaybackResponse from(PlaybackUrl url) {
        return new RecordingPlaybackResponse(url.url(), url.expiresAt());
    }

    @Override
    public String toString() {
        return "RecordingPlaybackResponse[url=***, expiresAt=" + expiresAt + "]";
    }
}
