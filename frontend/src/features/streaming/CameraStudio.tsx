import { useEffect, useState, useSyncExternalStore } from 'react';
import type { ApiClient } from '../../shared/api/apiClient';
import { BROADCAST_DETAIL_TEXT, type BroadcastDetail, STATUS_BADGE } from '../broadcast';
import type { EndingState } from './broadcastEnding';
import { createCameraStudioSession } from './cameraStudioSession';
import { supportsH264 } from './mediaConnection';
import styles from './PcStudio.module.css';
import { isPublishing } from './publisher';
import { MicrophoneControls, Preview, PublishControls } from './StudioParts';
import { CAMERA_FAILURE_TEXT, CAMERA_TEXT, MICROPHONE_FAILURE_TEXT, publishText, recordingNotice, STUDIO_TEXT } from './studioText';

interface CameraStudioProps {
  client: ApiClient;
  broadcast: BroadcastDetail;
  /** 카메라·마이크를 쓰거나 송출 중인지 알린다(FE-D118). 같은 함수를 계속 넘겨야 한다. */
  onActiveChange: (active: boolean) => void;
  /** 상태 자동 조회가 살아 있는가(FE-D103 (3)). */
  autoRefresh: boolean;
  ending: EndingState;
  onEnd: () => void;
}

/** 카메라 방송 스튜디오(FE-D119~FE-D123). 방송 상태(broadcast)는 서버 응답이고, 이 화면은 그 상태를 추정하지 않는다. */
export function CameraStudio({ client, broadcast, onActiveChange, autoRefresh, ending, onEnd }: CameraStudioProps) {
  const { id, status, reconnectDeadlineAt } = broadcast;
  const [studio] = useState(() => createCameraStudioSession({ client, broadcastId: id }));
  const state = useSyncExternalStore(studio.subscribe, studio.getState);

  const { camera, cameraPending, cameraFailure, microphone, microphonePending, microphoneFailure, microphoneMuted, wakeLockUnavailable, publish, videoCodec } = state;
  const [h264Supported] = useState(supportsH264);
  const notice = recordingNotice(videoCodec, h264Supported);
  const publishing = isPublishing(publish);
  const capturing = camera !== null || microphone !== null;
  const active = publishing || capturing || cameraPending || microphonePending;
  const ended = status === 'ENDED';
  const busy = cameraPending || publish.kind === 'preparing';

  useEffect(() => onActiveChange(active), [active, onActiveChange]);
  useEffect(() => () => studio.release(), [studio]);
  // 종료 요청 중에는 진행 중인 재연결만 취소하고 정상 송출은 유지한다(FE-D132 (5))
  useEffect(() => {
    if (ending.kind === 'ending') studio.cancelReconnect();
  }, [ending, studio]);
  // 서버가 종료를 확정했을 때만 정리한다. 조회 실패는 상태가 바뀌지 않아 여기에 오지 않는다.
  useEffect(() => {
    if (ended) studio.release();
  }, [ended, studio]);

  return (
    <>
      <p>
        <span className={STATUS_BADGE[status]}>{STUDIO_TEXT.broadcastStatus(BROADCAST_DETAIL_TEXT.status[status])}</span>
      </p>
      {/* live region은 미리 DOM에 두고 문구만 바꾼다 */}
      <p role="status">{ended ? STUDIO_TEXT.ended : publishText(publish)}</p>
      {!ended && (
        <>
          {camera === null ? (
            <p>{CAMERA_TEXT.previewEmpty}</p>
          ) : (
            // 전면 카메라는 거울처럼 보이게 미리보기만 뒤집는다. 송출 영상은 그대로다.
            <Preview stream={camera.stream} label={CAMERA_TEXT.preview} className={camera.facing === 'user' ? styles.cameraPreviewMirrored : styles.cameraPreview} />
          )}
          {camera !== null && <p className={styles.note}>{CAMERA_TEXT.previewMuted}</p>}
          <div role="alert">
            {cameraFailure !== null && <p>{CAMERA_FAILURE_TEXT[cameraFailure]}</p>}
            {microphoneFailure !== null && <p>{MICROPHONE_FAILURE_TEXT[microphoneFailure]}</p>}
            {/* 바꾸는 동안에는 이미 끈 카메라의 상태라 알리지 않는다 */}
            {!cameraPending && camera?.status === 'muted' && <p>{CAMERA_TEXT.muted}</p>}
            {!cameraPending && camera?.status === 'ended' && <p>{publishing ? CAMERA_TEXT.endedPublishing : CAMERA_TEXT.ended}</p>}
            {camera !== null && (microphone === null || microphoneMuted) && <p>{CAMERA_TEXT.noSound}</p>}
            {wakeLockUnavailable && <p>{CAMERA_TEXT.wakeLockUnavailable}</p>}
            {notice !== null && <p>{notice}</p>}
          </div>
          {notice === null && <p className={styles.note}>{STUDIO_TEXT.recordingPolicy}</p>}

          <div className={styles.actions}>
            {camera === null || camera.status === 'ended' ? (
              <button type="button" disabled={busy} onClick={() => void studio.openCamera()}>
                {camera === null ? CAMERA_TEXT.open : CAMERA_TEXT.reopen}
              </button>
            ) : (
              <button type="button" disabled={busy} onClick={() => void studio.switchCamera()}>
                {CAMERA_TEXT.switch}
              </button>
            )}
            <MicrophoneControls state={state} onOpen={(deviceId) => void studio.openMicrophone(deviceId)} onMute={studio.setMicrophoneMuted} />
          </div>
          {cameraPending && <p className={styles.note}>{CAMERA_TEXT.pending}</p>}

          <PublishControls
            publish={publish}
            status={status}
            deadline={reconnectDeadlineAt}
            autoRefresh={autoRefresh}
            ending={ending}
            ready={camera !== null && camera.status !== 'ended' && !cameraPending}
            capturing={capturing}
            releaseText={CAMERA_TEXT.release}
            onStart={studio.start}
            onReconnect={studio.reconnect}
            onEnd={onEnd}
            onRelease={studio.release}
          />
        </>
      )}
    </>
  );
}
