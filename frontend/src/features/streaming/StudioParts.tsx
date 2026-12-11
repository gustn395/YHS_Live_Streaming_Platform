import { useEffect, useId, useRef, useState } from 'react';
import type { BroadcastStatus } from '../broadcast/broadcastApi';
import type { MicrophoneState } from './microphone';
import styles from './PcStudio.module.css';
import { isPublishing, type PublishState } from './publisher';
import { STUDIO_TEXT } from './studioText';
import { useLeaveGuard } from './useLeaveGuard';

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

/** 미리보기는 항상 음소거한다. 소리를 내면 다시 캡처되어 울릴 수 있다(FE-D116 (3)). */
export function Preview({ stream, label, className }: { stream: MediaStream; label: string; className: string | undefined }) {
  const ref = useRef<HTMLVideoElement>(null);
  useEffect(() => {
    const video = ref.current;
    if (video === null) return;
    video.srcObject = stream;
    return () => {
      video.srcObject = null;
    };
  }, [stream]);
  return <video ref={ref} className={className} aria-label={label} autoPlay muted playsInline />;
}

interface MicrophoneControlsProps {
  state: Pick<MicrophoneState, 'microphone' | 'microphonePending' | 'microphones'> & { microphoneMuted: boolean };
  onOpen: (deviceId?: string) => void;
  onMute: (muted: boolean) => void;
}

/** 마이크 켜기·장치 변경·음소거. */
export function MicrophoneControls({ state: { microphone, microphonePending, microphones, microphoneMuted }, onOpen, onMute }: MicrophoneControlsProps) {
  if (microphone === null) {
    return (
      <button type="button" disabled={microphonePending} onClick={() => onOpen()}>
        {STUDIO_TEXT.openMicrophone}
      </button>
    );
  }
  return (
    <>
      <label>
        {STUDIO_TEXT.microphoneDevice}{' '}
        <select value={microphone.deviceId} onChange={(event) => onOpen(event.target.value)}>
          {microphones.map(({ deviceId, label }) => (
            <option key={deviceId} value={deviceId}>
              {label}
            </option>
          ))}
        </select>
      </label>
      <button type="button" onClick={() => onMute(!microphoneMuted)}>
        {microphoneMuted ? STUDIO_TEXT.unmute : STUDIO_TEXT.mute}
      </button>
    </>
  );
}

interface PublishControlsProps {
  publish: PublishState;
  status: BroadcastStatus;
  /** 시작할 캡처가 준비됐다. */
  ready: boolean;
  /** 켜 둔 캡처가 있다. */
  capturing: boolean;
  releaseText: string;
  onStart: () => void;
  /** 송출을 중단하고 캡처를 모두 정리한다. */
  onRelease: () => void;
}

/** 방송 시작·중단과 중단·이탈 확인(FE-D117). */
export function PublishControls({ publish, status, ready, capturing, releaseText, onStart, onRelease }: PublishControlsProps) {
  const [confirmingStop, setConfirmingStop] = useState(false);
  const stopRef = useRef<HTMLButtonElement>(null);
  const publishing = isPublishing(publish);
  const blocker = useLeaveGuard(publishing);
  const leaving = blocker.state === 'blocked';

  const keep = () => {
    if (blocker.state === 'blocked') blocker.reset();
    setConfirmingStop(false);
    stopRef.current?.focus();
  };
  const start = () => {
    // 지난 송출에서 열어 둔 중단 확인이 다시 뜨지 않게 한다.
    setConfirmingStop(false);
    onStart();
  };
  const stop = () => {
    setConfirmingStop(false);
    onRelease();
  };

  return (
    <>
      <div className={styles.actions}>
        {publishing ? (
          <button type="button" ref={stopRef} onClick={() => setConfirmingStop(true)}>
            {STUDIO_TEXT.stop}
          </button>
        ) : (
          <button type="button" disabled={status !== 'READY' || !ready} onClick={start}>
            {STUDIO_TEXT.start}
          </button>
        )}
        {!publishing && capturing && (
          <button type="button" onClick={onRelease}>
            {releaseText}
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
  );
}
