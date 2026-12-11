package com.yhs.livestreaming.streaming.in;

import com.yhs.livestreaming.streaming.app.PublishSignal;
import com.yhs.livestreaming.streaming.app.PublishSignalService;
import io.swagger.v3.oas.annotations.Hidden;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * MediaMTX Hook의 송출 시작·끊김 신호를 받는 내부 엔드포인트(ST-D025·ST-D026·ST-D028). 비밀은 전용 보안 체인이 먼저 검사한다
 * ({@link MediaMtxAuthSecurityConfig}). 응답은 본문이 없고 상태 코드로만 재전송 여부를 알린다: 503이면 다시 보내고 4xx면 멈춘다.
 * 본문은 Hook 스크립트(BusyBox wget)가 만들기 쉬운 폼 형식이다. 공개 API가 아니라 API 문서에 싣지 않는다.
 */
@Hidden
@RestController
class MediaMtxSignalController {

    static final String PATH = "/internal/streaming/mediamtx/signals";

    private final PublishSignalService signals;

    MediaMtxSignalController(PublishSignalService signals) {
        this.signals = signals;
    }

    @PostMapping(path = PATH, consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    ResponseEntity<Void> receive(@RequestParam(required = false) String event,
                                 @RequestParam(required = false) String sourceType,
                                 @RequestParam(required = false) String sourceId,
                                 @RequestParam(required = false) String path) {
        HttpStatus status = switch (signals.handle(new PublishSignal(event, sourceType, sourceId, path))) {
            case HANDLED -> HttpStatus.NO_CONTENT;
            case INVALID -> HttpStatus.BAD_REQUEST;
            case AMBIGUOUS -> HttpStatus.CONFLICT;
            case RETRY -> HttpStatus.SERVICE_UNAVAILABLE;
        };
        return ResponseEntity.status(status).build();
    }
}
