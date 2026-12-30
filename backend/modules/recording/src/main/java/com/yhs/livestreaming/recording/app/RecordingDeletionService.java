package com.yhs.livestreaming.recording.app;

import com.yhs.livestreaming.broadcast.app.api.BroadcastInfoQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import com.yhs.livestreaming.recording.domain.Recording;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 다시보기 삭제(RC-D069·RC-D070). 삭제를 DB에 커밋하는 것까지만 한다. 파일과 객체는 {@link PurgeService}가 나중에 지우므로 Storage 장애가 요청을
 * 실패시키지 않는다.
 */
@Service
public class RecordingDeletionService {

    private static final Logger log = LoggerFactory.getLogger(RecordingDeletionService.class);

    private final RecordingRepository recordings;
    private final BroadcastQueryApi broadcasts;
    private final BroadcastInfoQueryApi info;
    private final ReplayQueryService replays;
    private final PurgeStore purges;
    private final UploadService uploads;
    /** 삭제 이벤트를 받은 방송. 재시작하면 사라지지만 대사가 다시 찾는다({@link RecordingReconcileService}). */
    private final Set<Long> requested = ConcurrentHashMap.newKeySet();

    public RecordingDeletionService(RecordingRepository recordings, BroadcastQueryApi broadcasts,
                                    BroadcastInfoQueryApi info, ReplayQueryService replays, PurgeStore purges,
                                    UploadService uploads) {
        this.recordings = recordings;
        this.broadcasts = broadcasts;
        this.info = info;
        this.replays = replays;
        this.purges = purges;
        this.uploads = uploads;
    }

    /**
     * 소유자가 다시보기만 지운다. 방송·채팅·댓글은 그대로다.
     *
     * @throws BusinessException 없거나 이미 지웠거나 볼 수 없는 타인의 녹화(404), 볼 수 있는 타인의 녹화(403), 끝나지 않은 방송(409)
     */
    public void delete(long recordingId, long memberId) {
        Recording recording = recordings.findById(recordingId).orElseThrow(RecordingErrorCode.NOT_FOUND::toException);
        BroadcastStatusView broadcast = broadcasts.findStatus(recording.getBroadcastId())
                .orElseThrow(RecordingErrorCode.NOT_FOUND::toException);
        if (broadcast.ownerId() != memberId) {
            replays.getVisible(recordingId); // 볼 수 없으면 여기서 404다. 녹화가 있다는 것을 알리지 않는다
            throw new BusinessException(CommonErrorCode.ACCESS_DENIED, "다시보기를 삭제할 권한이 없습니다.");
        }
        if (recording.isDeleted()) {
            throw RecordingErrorCode.NOT_FOUND.toException();
        }
        if (broadcast.status() != BroadcastState.ENDED) {
            throw RecordingErrorCode.DELETE_NOT_ALLOWED.toException();
        }
        if (!purges.delete(recordingId)) {
            throw RecordingErrorCode.NOT_FOUND.toException(); // 그 사이 다른 요청이 지웠다
        }
        uploads.cancel(recordingId);
    }

    /** 방송이 삭제됐다는 신호를 받았다. 방송 처리 스레드에서 부르므로 적어 두기만 한다. */
    public void request(long broadcastId) {
        requested.add(broadcastId);
    }

    /** 신호를 받은 방송이 정말 없는지 한 번 조회하고 지운다. 조회하지 못하면 다음에 다시 한다. 예외를 던지지 않는다. */
    public void processRequested() {
        for (long broadcastId : List.copyOf(requested)) {
            try {
                if (info.findOverview(broadcastId).isEmpty()) {
                    purges.deleteOfBroadcast(broadcastId).ifPresent(uploads::cancel);
                }
                requested.remove(broadcastId);
            } catch (RuntimeException ex) {
                log.warn("방송 삭제를 확인하지 못했다(다음 검사에 다시 한다): broadcastId={}, type={}", broadcastId,
                        ex.getClass().getName());
            }
        }
    }
}
