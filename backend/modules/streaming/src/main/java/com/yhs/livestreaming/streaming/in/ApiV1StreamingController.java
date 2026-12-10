package com.yhs.livestreaming.streaming.in;

import com.yhs.livestreaming.global.auth.AuthenticatedMember;
import com.yhs.livestreaming.global.auth.CurrentMember;
import com.yhs.livestreaming.streaming.app.StreamStartService;
import com.yhs.livestreaming.streaming.in.dto.StreamStartResponse;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 송출 제어 REST(ST-W09). global 보안 체인이 인증·CSRF를 먼저 검사한다(G-D004, G-D014). 송출자는 인증 주체에서만 꺼낸다. 오류는
 * ProblemDetail이다(ST-D023 (1)).
 */
@RestController
@RequestMapping("/api/v1/broadcasts")
public class ApiV1StreamingController implements ApiV1StreamingSpec {

    private final StreamStartService streams;

    ApiV1StreamingController(StreamStartService streams) {
        this.streams = streams;
    }

    @Override
    @PostMapping("/{id:\\d+}/start")
    public ResponseEntity<StreamStartResponse> start(@PathVariable long id, @CurrentMember AuthenticatedMember me) {
        StreamStartResponse body = StreamStartResponse.from(streams.start(id, me.memberId()));
        // 자격증명 원문이 들어 있어 캐시에 남기지 않는다(ST-D020 (1))
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(body);
    }
}
