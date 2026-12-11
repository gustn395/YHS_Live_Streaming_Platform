import { useEffect, useId, useRef, useState, useSyncExternalStore } from 'react';
import { useBlocker } from 'react-router';
import type { ApiClient } from '../../shared/api/apiClient';
import type { BroadcastDetail } from '../broadcast/broadcastApi';
import { STATUS_BADGE } from '../broadcast/broadcastDisplay';
import { BROADCAST_DETAIL_TEXT } from '../broadcast/broadcastText';
import { createStudioSession, type StudioSessionState } from './studioSession';
import styles from './PcStudio.module.css';
import { isPublishing } from './publisher';
import { MICROPHONE_FAILURE_TEXT, publishText, SCREEN_FAILURE_TEXT, STUDIO_TEXT } from './studioText';

interface PcStudioProps {
  client: ApiClient;
  broadcast: BroadcastDetail;
  /** 화면·마이크를 쓰거나 송출 중인지 알린다(FE-D118). 같은 함수를 계속 넘겨야 한다. */
  onActiveChange: (active: boolean) => void;
}

/** 송출 중 화면 이탈을 막는다(FE-D117). React 이동은 blocker로 확인 영역을 열고, 브라우저 이탈은 브라우저의 확인 창을 쓴다. */
function useLeaveGuard(active: boolean) {
  const blocker = useBlocker(({ currentLocation, nextLocation }) => active && nextLocation.pathname !== currentLocation.pathname);
  // 확인하는 동안 송출이 끝나면 사용자가 고르지 않은 이동은 취소하고 결과를 보인다.
  useEffect(() => {
    if (!active && blocker.state === 'blocked') blocker.reset();
  }, [active, blocker]);
  useEffect(() => {
    if (!active) return;
    const onBeforeUnload = (event: BeforeUnloadEvent) => event.preventDefault();
    window.addEventListener('beforeunload', onBeforeUnload);
    return () => window.removeEventListener('beforeunload', onBeforeUnload);
  }, [active]);
  return blocker;
}

/** 화면 안에서 확인받는다(브라우저 대화상자 없음). 열리면 안전한 쪽인 "계속 송출하기"에 포커스를 둔다. */
function ConfirmPanel({ title, confirm, onConfirm, onKeep }: { title: string; confirm: string; onConfirm: () => void; onKeep: () => void }) {
  const titleId = useId();
  const bodyId = useId();
  const keepRef = useRef<HTMLButtonElement>(null);
  useEffect(() => keepRef.current?.focus(), []);
  return (
    <div role="alertdialog" aria-labelledby={titleId} aria-describedby={bodyId} className={styles.confirm}>
      <p id={titleId}>
        <strong>{title}</strong>
      </p>
      <p id={bodyId}>{STUDIO_TEXT.confirmBody}</p>
      <div className={styles.actions}>
        <button type="button" ref={keepRef} onClick={onKeep}>
          {STUDIO_TEXT.keep}
        </button>
        <button type="button" onClick={onConfirm}>
          {confirm}
        </button>
      </div>
    </div>
  );
}

/** 미리보기는 항상 음소거한다. 소리를 내면 화면 소리로 다시 캡처되어 울릴 수 있다(FE-D116 (3)). */
function Preview({ stream }: { stream: MediaStream }) {
  const ref = useRef<HTMLVideoElement>(null);
  useEffect(() => {
    const video = ref.current;
    if (video === null) return;
    video.srcObject = stream;
    return () => {
      video.srcObject = null;
    };
  }, [stream]);
  return <video ref={ref} className={styles.preview} aria-label={STUDIO_TEXT.preview} autoPlay muted playsInline />;
}

/** 지금 시청자에게 나갈 소리가 하나라도 있는가. */
const hasSound = ({ screen, microphone, microphoneMuted }: StudioSessionState) => screen?.hasAudio === true || (microphone !== null && !microphoneMuted);

/** PC 방송 스튜디오(FE-D113~FE-D117). 방송 상태(broadcast)는 서버 응답이고, 이 화면은 그 상태를 추정하지 않는다. */
export function PcStudio({ client, broadcast, onActiveChange }: PcStudioProps) {
  const { id, status } = broadcast;
  const [studio] = useState(() => createStudioSession({ client, broadcastId: id }));
  const state = useSyncExternalStore(studio.subscribe, studio.getState);
  const [confirmingStop, setConfirmingStop] = useState(false);
  const stopRef = useRef<HTMLButtonElement>(null);

  const { screen, selecting, screenFailure, microphone, microphonePending, microphoneFailure, microphones, microphoneMuted, publish } = state;
  const publishing = isPublishing(publish);
  const active = publishing || screen !== null || microphone !== null;
  const ended = status === 'ENDED';
  const blocker = useLeaveGuard(publishing);

  useEffect(() => onActiveChange(active), [active, onActiveChange]);
  useEffect(() => () => studio.release(), [studio]);
  // 서버가 종료를 확정했을 때만 정리한다. 조회 실패는 상태가 바뀌지 않아 여기에 오지 않는다.
  useEffect(() => {
    if (ended) studio.release();
  }, [ended, studio]);

  const keep = () => {
    if (blocker.state === 'blocked') blocker.reset();
    setConfirmingStop(false);
    stopRef.current?.focus();
  };
  const start = () => {
    // 지난 송출에서 열어 둔 중단 확인이 다시 뜨지 않게 한다.
    setConfirmingStop(false);
    studio.start();
  };
  const stop = () => {
    setConfirmingStop(false);
    studio.release();
  };
  const leaving = blocker.state === 'blocked';

  return (
    <>
      <p>
        <span className={STATUS_BADGE[status]}>{STUDIO_TEXT.broadcastStatus(BROADCAST_DETAIL_TEXT.status[status])}</span>
      </p>
      {/* live region은 미리 DOM에 두고 문구만 바꾼다 */}
      <p role="status">{ended ? STUDIO_TEXT.ended : publishText(publish)}</p>
      {!ended && (
        <>
          {screen === null ? <p>{STUDIO_TEXT.previewEmpty}</p> : <Preview stream={screen.stream} />}
          {screen !== null && <p className={styles.note}>{STUDIO_TEXT.previewMuted}</p>}
          <div role="alert">
            {screenFailure !== null && <p>{SCREEN_FAILURE_TEXT[screenFailure]}</p>}
            {microphoneFailure !== null && <p>{MICROPHONE_FAILURE_TEXT[microphoneFailure]}</p>}
            {screen?.ended === true && <p>{publishing ? STUDIO_TEXT.screenEndedPublishing : STUDIO_TEXT.screenEnded}</p>}
            {screen !== null && !hasSound(state) && <p>{STUDIO_TEXT.noSound}</p>}
          </div>
          {screen !== null && !screen.ended && !screen.hasAudio && <p className={styles.note}>{STUDIO_TEXT.noScreenAudio}</p>}

          <div className={styles.actions}>
            <button type="button" disabled={selecting || publish.kind === 'preparing'} onClick={() => void studio.selectScreen()}>
              {screen === null ? STUDIO_TEXT.selectScreen : STUDIO_TEXT.changeScreen}
            </button>
            {microphone === null ? (
              <button type="button" disabled={microphonePending} onClick={() => void studio.openMicrophone()}>
                {STUDIO_TEXT.openMicrophone}
              </button>
            ) : (
              <>
                <label>
                  {STUDIO_TEXT.microphoneDevice}{' '}
                  <select value={microphone.deviceId} onChange={(event) => void studio.openMicrophone(event.target.value)}>
                    {microphones.map(({ deviceId, label }) => (
                      <option key={deviceId} value={deviceId}>
                        {label}
                      </option>
                    ))}
                  </select>
                </label>
                <button type="button" onClick={() => studio.setMicrophoneMuted(!microphoneMuted)}>
                  {microphoneMuted ? STUDIO_TEXT.unmute : STUDIO_TEXT.mute}
                </button>
              </>
            )}
          </div>
          {selecting && <p className={styles.note}>{STUDIO_TEXT.selecting}</p>}

          <div className={styles.actions}>
            {publishing ? (
              <button type="button" ref={stopRef} onClick={() => setConfirmingStop(true)}>
                {STUDIO_TEXT.stop}
              </button>
            ) : (
              <button type="button" disabled={status !== 'READY' || screen === null || screen.ended || selecting} onClick={start}>
                {STUDIO_TEXT.start}
              </button>
            )}
            {publish.kind === 'failed' && active && (
              <button type="button" onClick={() => studio.release()}>
                {STUDIO_TEXT.releaseCapture}
              </button>
            )}
          </div>
          {!publishing && status !== 'READY' && <p>{STUDIO_TEXT.cannotStart}</p>}
          {publishing && leaving && (
            <ConfirmPanel key="leave" title={STUDIO_TEXT.confirmLeaveTitle} confirm={STUDIO_TEXT.confirmLeave} onConfirm={() => blocker.proceed()} onKeep={keep} />
          )}
          {publishing && confirmingStop && !leaving && (
            <ConfirmPanel key="stop" title={STUDIO_TEXT.confirmStopTitle} confirm={STUDIO_TEXT.confirmStop} onConfirm={stop} onKeep={keep} />
          )}
        </>
      )}
    </>
  );
}
