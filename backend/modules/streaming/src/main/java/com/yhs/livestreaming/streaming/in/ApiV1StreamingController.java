package com.yhs.livestreaming.streaming.in;

import com.yhs.livestreaming.global.auth.AuthenticatedMember;
import com.yhs.livestreaming.global.auth.CurrentMember;
import com.yhs.livestreaming.streaming.app.StartedStream;
import com.yhs.livestreaming.streaming.app.StreamPlaybackService;
import com.yhs.livestreaming.streaming.app.StreamStartService;
import com.yhs.livestreaming.streaming.app.StreamStopService;
import com.yhs.livestreaming.streaming.app.ViewerCountService;
import com.yhs.livestreaming.streaming.in.dto.StreamPlaybackResponse;
import com.yhs.livestreaming.streaming.in.dto.StreamStartResponse;
import com.yhs.livestreaming.streaming.in.dto.StreamStatusResponse;
import com.yhs.livestreaming.streaming.in.dto.StreamStopResponse;
import com.yhs.livestreaming.streaming.in.dto.ViewerCountResponse;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 송출 제어(ST-W09·ST-W12·ST-W13)와 공개 시청 정보(ST-W11) REST. global 보안 체인이 인증·CSRF를 먼저 검사한다(G-D004, G-D014). 송출자는
 * 인증 주체에서만 꺼낸다. 오류는 ProblemDetail이다(ST-D023 (1)·ST-D035·ST-D036).
 */
@RestController
@RequestMapping("/api/v1/broadcasts")
public class ApiV1StreamingController implements ApiV1StreamingSpec {

    private final StreamStartService streams;
    private final StreamStopService stops;
    private final StreamPlaybackService playbacks;
    private final ViewerCountService viewers;

    ApiV1StreamingController(StreamStartService streams, StreamStopService stops, StreamPlaybackService playbacks,
                             ViewerCountService viewers) {
        this.streams = streams;
        this.stops = stops;
        this.playbacks = playbacks;
        this.viewers = viewers;
    }

    @Override
    @PostMapping("/{id:\\d+}/start")
    public ResponseEntity<StreamStartResponse> start(@PathVariable long id, @CurrentMember AuthenticatedMember me) {
        return issued(streams.start(id, me.memberId()));
    }

    @Override
    @PostMapping("/{id:\\d+}/reconnect")
    public ResponseEntity<StreamStartResponse> reconnect(@PathVariable long id, @CurrentMember AuthenticatedMember me) {
        return issued(streams.reconnect(id, me.memberId()));
    }

    @Override
    @PostMapping("/{id:\\d+}/stop")
    public ResponseEntity<StreamStopResponse> stop(@PathVariable long id, @CurrentMember AuthenticatedMember me) {
        return ResponseEntity.ok(StreamStopResponse.from(stops.stop(id, me.memberId())));
    }

    @Override
    @GetMapping("/{id:\\d+}/stream")
    public ResponseEntity<StreamPlaybackResponse> getPlayback(@PathVariable long id) {
        return ResponseEntity.ok(StreamPlaybackResponse.from(playbacks.playback(id)));
    }

    @Override
    @GetMapping("/{id:\\d+}/stream/status")
    public ResponseEntity<StreamStatusResponse> getStreamStatus(@PathVariable long id) {
        return ResponseEntity.ok(StreamStatusResponse.from(playbacks.status(id)));
    }

    @Override
    @GetMapping("/{id:\\d+}/viewers")
    public ResponseEntity<ViewerCountResponse> getViewerCount(@PathVariable long id) {
        return ResponseEntity.ok(ViewerCountResponse.from(viewers.count(id)));
    }

    private static ResponseEntity<StreamStartResponse> issued(StartedStream stream) {
        // 자격증명 원문이 들어 있어 캐시에 남기지 않는다(ST-D020 (1))
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(StreamStartResponse.from(stream));
    }
}
