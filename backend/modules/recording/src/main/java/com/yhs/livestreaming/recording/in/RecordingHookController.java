package com.yhs.livestreaming.recording.in;

import com.yhs.livestreaming.recording.app.HookResult;
import com.yhs.livestreaming.recording.app.RecordingIngestService;
import io.swagger.v3.oas.annotations.Hidden;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * MediaMTX 녹화 Hook(파일 생성·완료)을 받는 내부 엔드포인트(RC-D015 (1)). 비밀은 전용 보안 체인이 먼저 검사한다
 * ({@link RecordingHookSecurityConfig}). 응답은 본문 없이 상태 코드만 쓴다: 503이면 다시 보내고 4xx면 멈춘다. 공개 API가 아니라 API
 * 문서에 싣지 않는다.
 */
@Hidden
@RestController
class RecordingHookController {

    static final String PATH = "/internal/recording/mediamtx/segments";

    private final RecordingIngestService ingest;
    /** 주기 검사를 끄면 없다. */
    private final ObjectProvider<RecordingInspectionRunner> runner;

    RecordingHookController(RecordingIngestService ingest, ObjectProvider<RecordingInspectionRunner> runner) {
        this.ingest = ingest;
        this.runner = runner;
    }

    @PostMapping(path = PATH, consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    ResponseEntity<Void> receive(@RequestParam(defaultValue = "") String event,
                                 @RequestParam(required = false) String path,
                                 @RequestParam(required = false) String segmentPath,
                                 @RequestParam(required = false) String duration) {
        HookResult result = switch (event) {
            case "create" -> ingest.segmentCreated(path, segmentPath);
            case "complete" -> ingest.segmentCompleted(path, segmentPath, duration);
            default -> HookResult.INVALID;
        };
        if (result == HookResult.HANDLED && "create".equals(event)) {
            runner.ifAvailable(RecordingInspectionRunner::wake); // 다음 주기를 기다리지 않고 코덱을 확인한다(RC-D032 (1))
        }
        return ResponseEntity.status(switch (result) {
            case HANDLED -> HttpStatus.NO_CONTENT;
            case INVALID -> HttpStatus.BAD_REQUEST;
            case UNMAPPED -> HttpStatus.NOT_FOUND;
            case RETRY -> HttpStatus.SERVICE_UNAVAILABLE;
        }).build();
    }
}
