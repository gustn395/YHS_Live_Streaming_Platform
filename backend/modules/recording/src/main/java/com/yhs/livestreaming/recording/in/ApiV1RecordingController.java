package com.yhs.livestreaming.recording.in;

import com.yhs.livestreaming.global.auth.AuthenticatedMember;
import com.yhs.livestreaming.global.auth.CurrentMember;
import com.yhs.livestreaming.recording.app.OwnerRecordingService;
import com.yhs.livestreaming.recording.app.PlaybackService;
import com.yhs.livestreaming.recording.app.RecordingDeletionService;
import com.yhs.livestreaming.recording.app.ReplayQueryService;
import com.yhs.livestreaming.recording.in.dto.RecordingDetailResponse;
import com.yhs.livestreaming.recording.in.dto.RecordingPageResponse;
import com.yhs.livestreaming.recording.in.dto.RecordingPlaybackResponse;
import com.yhs.livestreaming.recording.in.dto.RecordingStatusResponse;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 다시보기 조회·재생·삭제 REST(RC-W08·RC-W09). 소유자의 녹화 상태와 삭제만 인증이 필요하고 나머지는 비로그인으로 부를 수 있다({@link RecordingPublicEndpoints}).
 */
@RestController
@RequestMapping("/api/v1")
public class ApiV1RecordingController implements ApiV1RecordingSpec {

    private final ReplayQueryService replays;
    private final PlaybackService playback;
    private final OwnerRecordingService ownerRecordings;
    private final RecordingDeletionService deletions;

    ApiV1RecordingController(ReplayQueryService replays, PlaybackService playback,
                             OwnerRecordingService ownerRecordings, RecordingDeletionService deletions) {
        this.replays = replays;
        this.playback = playback;
        this.ownerRecordings = ownerRecordings;
        this.deletions = deletions;
    }

    @Override
    @GetMapping("/recordings")
    public RecordingPageResponse listRecordings(@RequestParam(required = false) Integer page,
                                                @RequestParam(required = false) Integer size) {
        return RecordingPageResponse.from(replays.list(page, size));
    }

    @Override
    @GetMapping("/broadcasts/{broadcastId:\\d+}/recordings")
    public RecordingPageResponse listBroadcastRecordings(@PathVariable long broadcastId,
                                                         @RequestParam(required = false) Integer page,
                                                         @RequestParam(required = false) Integer size) {
        return RecordingPageResponse.from(replays.listByBroadcast(broadcastId, page, size));
    }

    @Override
    @GetMapping("/recordings/{recordingId:\\d+}")
    public RecordingDetailResponse getRecording(@PathVariable long recordingId) {
        return RecordingDetailResponse.from(replays.get(recordingId));
    }

    @Override
    @DeleteMapping("/recordings/{recordingId:\\d+}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteRecording(@PathVariable long recordingId, @CurrentMember AuthenticatedMember me) {
        deletions.delete(recordingId, me.memberId());
    }

    @Override
    @GetMapping("/recordings/{recordingId:\\d+}/playback")
    public ResponseEntity<RecordingPlaybackResponse> issuePlaybackUrl(@PathVariable long recordingId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(RecordingPlaybackResponse.from(playback.issue(recordingId)));
    }

    @Override
    @GetMapping("/broadcasts/{broadcastId:\\d+}/recording/status")
    public ResponseEntity<RecordingStatusResponse> getRecordingStatus(@PathVariable long broadcastId,
                                                                      @CurrentMember AuthenticatedMember me) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(RecordingStatusResponse.from(ownerRecordings.get(broadcastId, me.memberId())));
    }
}
