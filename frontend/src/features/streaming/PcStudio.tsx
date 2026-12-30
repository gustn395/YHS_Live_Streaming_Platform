import { useEffect, useState, useSyncExternalStore } from 'react';
import type { ApiClient } from '../../shared/api/apiClient';
import { BROADCAST_DETAIL_TEXT, type BroadcastDetail, STATUS_BADGE } from '../broadcast';
import type { EndingState } from './broadcastEnding';
import { createStudioSession, type StudioSessionState } from './studioSession';
import { supportsH264 } from './mediaConnection';
import styles from './PcStudio.module.css';
import { isPublishing } from './publisher';
import { MicrophoneControls, Preview, PublishControls } from './StudioParts';
import { MICROPHONE_FAILURE_TEXT, publishText, recordingNotice, SCREEN_FAILURE_TEXT, STUDIO_TEXT } from './studioText';

interface PcStudioProps {
  client: ApiClient;
  broadcast: BroadcastDetail;
  /** 화면·마이크를 쓰거나 송출 중인지 알린다(FE-D118). 같은 함수를 계속 넘겨야 한다. */
  onActiveChange: (active: boolean) => void;
  /** 상태 자동 조회가 살아 있는가(FE-D103 (3)). */
  autoRefresh: boolean;
  ending: EndingState;
  onEnd: () => void;
}

/** 지금 시청자에게 나갈 소리가 하나라도 있는가. */
const hasSound = ({ screen, microphone, microphoneMuted }: StudioSessionState) => screen?.hasAudio === true || (microphone !== null && !microphoneMuted);

/** PC 방송 스튜디오(FE-D113~FE-D117). 방송 상태(broadcast)는 서버 응답이고, 이 화면은 그 상태를 추정하지 않는다. */
export function PcStudio({ client, broadcast, onActiveChange, autoRefresh, ending, onEnd }: PcStudioProps) {
  const { id, status, reconnectDeadlineAt } = broadcast;
  const [studio] = useState(() => createStudioSession({ client, broadcastId: id }));
  const state = useSyncExternalStore(studio.subscribe, studio.getState);

  const { screen, selecting, screenFailure, microphone, microphonePending, microphoneFailure, publish, videoCodec } = state;
  const [h264Supported] = useState(supportsH264);
  const notice = recordingNotice(videoCodec, h264Supported);
  const publishing = isPublishing(publish);
  const capturing = screen !== null || microphone !== null;
  const active = publishing || capturing || selecting || microphonePending;
  const ended = status === 'ENDED';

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
          {screen === null ? <p>{STUDIO_TEXT.previewEmpty}</p> : <Preview stream={screen.stream} label={STUDIO_TEXT.preview} className={styles.preview} />}
          {screen !== null && <p className={styles.note}>{STUDIO_TEXT.previewMuted}</p>}
          <div role="alert">
            {screenFailure !== null && <p>{SCREEN_FAILURE_TEXT[screenFailure]}</p>}
            {microphoneFailure !== null && <p>{MICROPHONE_FAILURE_TEXT[microphoneFailure]}</p>}
            {screen?.ended === true && <p>{publishing ? STUDIO_TEXT.screenEndedPublishing : STUDIO_TEXT.screenEnded}</p>}
            {screen !== null && !hasSound(state) && <p>{STUDIO_TEXT.noSound}</p>}
            {notice !== null && <p>{notice}</p>}
          </div>
          {notice === null && <p className={styles.note}>{STUDIO_TEXT.recordingPolicy}</p>}
          {screen !== null && !screen.ended && !screen.hasAudio && <p className={styles.note}>{STUDIO_TEXT.noScreenAudio}</p>}

          <div className={styles.actions}>
            <button type="button" disabled={selecting || publish.kind === 'preparing'} onClick={() => void studio.selectScreen()}>
              {screen === null ? STUDIO_TEXT.selectScreen : STUDIO_TEXT.changeScreen}
            </button>
            <MicrophoneControls state={state} onOpen={(deviceId) => void studio.openMicrophone(deviceId)} onMute={studio.setMicrophoneMuted} />
          </div>
          {selecting && <p className={styles.note}>{STUDIO_TEXT.selecting}</p>}

          <PublishControls
            publish={publish}
            status={status}
            deadline={reconnectDeadlineAt}
            autoRefresh={autoRefresh}
            ending={ending}
            ready={screen !== null && !screen.ended && !selecting}
            capturing={capturing}
            releaseText={STUDIO_TEXT.releaseCapture}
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
