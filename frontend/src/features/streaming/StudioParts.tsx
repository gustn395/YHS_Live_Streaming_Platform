import { useEffect, useId, useRef, useState } from 'react';
import { remainingUntil, waitUntil } from '../../shared/time/deadline';
import { parseIsoInstant } from '../../shared/time/isoInstant';
import type { BroadcastStatus } from '../broadcast/broadcastApi';
import { ReconnectCountdown } from '../broadcast/ReconnectCountdown';
import type { EndingState } from './broadcastEnding';
import type { MicrophoneState } from './microphone';
import styles from './PcStudio.module.css';
import { canReplaceByReconnect, isPublishing, type PublishState } from './publisher';
import { STUDIO_TEXT } from './studioText';
import { useLeaveGuard } from './useLeaveGuard';

/** 화면 안에서 확인받는다(브라우저 대화상자 없음). 열리면 안전한 쪽인 "계속 송출하기"에 포커스를 둔다. */
function ConfirmPanel({ title, body, confirm, onConfirm, onKeep }: { title: string; body: string; confirm: string; onConfirm: () => void; onKeep: () => void }) {
  const titleId = useId();
  const bodyId = useId();
  const keepRef = useRef<HTMLButtonElement>(null);
  useEffect(() => keepRef.current?.focus(), []);
  return (
    <div role="alertdialog" aria-labelledby={titleId} aria-describedby={bodyId} className={styles.confirm}>
      <p id={titleId}>
        <strong>{title}</strong>
      </p>
      <p id={bodyId}>{body}</p>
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
  /** 서버가 준 재연결 마감(INTERRUPTED일 때). */
  deadline: string | null;
  /** 상태 자동 조회가 살아 있는가(조회 실패로 멈췄으면 false). 마감 뒤 안내 문구를 고른다(FE-D103 (3)). */
  autoRefresh: boolean;
  ending: EndingState;
  /** 시작할 캡처가 준비됐다. */
  ready: boolean;
  /** 켜 둔 캡처가 있다. */
  capturing: boolean;
  releaseText: string;
  onStart: () => void;
  onReconnect: () => void;
  /** 송출을 중단하고 캡처를 모두 정리한다. */
  onRelease: () => void;
  /** 방송 종료 API를 보낸다(FE-D132). */
  onEnd: () => void;
}

/** 서버 마감 전인가. 마감 시각에 false로 바뀐다(FE-D103의 계산을 그대로 쓴다). 방송 상태는 바꾸지 않는다. */
function useBeforeDeadline(deadline: string | null): boolean {
  const deadlineMs = deadline === null ? null : parseIsoInstant(deadline, 'reconnectDeadlineAt');
  const [passed, setPassed] = useState<number | null>(null);
  useEffect(() => {
    if (deadlineMs === null) return;
    return waitUntil(deadlineMs, () => setPassed(deadlineMs));
  }, [deadlineMs]);
  return deadlineMs !== null && passed !== deadlineMs && remainingUntil(deadlineMs) > 0;
}

type Confirming = 'stop' | 'end' | null;

/** 방송 시작·재연결·송출 중단·방송 종료와 그 확인(FE-D117, FE-D130, FE-D132). */
export function PublishControls(props: PublishControlsProps) {
  const { publish, status, deadline, autoRefresh, ending, ready, capturing, releaseText, onStart, onReconnect, onRelease, onEnd } = props;
  const [confirming, setConfirming] = useState<Confirming>(null);
  const stopRef = useRef<HTMLButtonElement>(null);
  const endRef = useRef<HTMLButtonElement>(null);
  const publishing = isPublishing(publish);
  const blocker = useLeaveGuard(publishing);
  const leaving = blocker.state === 'blocked';
  const beforeDeadline = useBeforeDeadline(status === 'INTERRUPTED' ? deadline : null);
  const endingBusy = ending.kind === 'ending';
  const canEnd = status === 'LIVE' || status === 'INTERRUPTED';
  // 끊긴 채 남은 연결은 서버가 INTERRUPTED로 확인하면 재연결로 교체할 수 있다(isPublishing의 뜻은 그대로다)
  const replaceable = status === 'INTERRUPTED' && canReplaceByReconnect(publish);
  const canReconnect = replaceable && ready && beforeDeadline && !endingBusy;

  const keep = () => {
    // 이탈 확인은 송출 중단 확인이므로 송출 중단 버튼으로 돌아간다.
    const back = !leaving && confirming === 'end' ? endRef : stopRef;
    if (blocker.state === 'blocked') blocker.reset();
    setConfirming(null);
    back.current?.focus();
  };
  const start = () => {
    // 지난 송출에서 열어 둔 확인이 다시 뜨지 않게 한다.
    setConfirming(null);
    onStart();
  };
  const reconnect = () => {
    setConfirming(null);
    // 누른 순간에도 마감을 다시 확인한다. 판정은 서버가 한다(FE-D130 (2))
    if (!canReconnect || deadline === null || remainingUntil(parseIsoInstant(deadline, 'reconnectDeadlineAt')) <= 0) return;
    onReconnect();
    // 끊긴 연결을 바꾸는 중이면 누른 버튼이 사라지므로 남아 있는 송출 중단 버튼으로 포커스를 옮긴다
    if (publishing) stopRef.current?.focus();
  };
  const stop = () => {
    setConfirming(null);
    onRelease();
  };
  const end = () => {
    setConfirming(null);
    onEnd();
  };
  const reconnectButton = (
    <button type="button" disabled={!canReconnect} onClick={reconnect}>
      {STUDIO_TEXT.reconnect}
    </button>
  );

  return (
    <>
      <div className={styles.actions}>
        {publishing && replaceable && reconnectButton}
        {publishing ? (
          <button type="button" ref={stopRef} onClick={() => setConfirming('stop')}>
            {STUDIO_TEXT.stop}
          </button>
        ) : status === 'INTERRUPTED' ? (
          reconnectButton
        ) : (
          status === 'READY' && (
            <button type="button" disabled={!ready} onClick={start}>
              {STUDIO_TEXT.start}
            </button>
          )
        )}
        {!publishing && capturing && (
          <button type="button" onClick={onRelease}>
            {releaseText}
          </button>
        )}
        {canEnd && (
          <button type="button" ref={endRef} aria-disabled={endingBusy} onClick={() => !endingBusy && setConfirming('end')}>
            {STUDIO_TEXT.end}
          </button>
        )}
      </div>
      {!publishing && status === 'LIVE' && <p>{STUDIO_TEXT.checkingDisconnect}</p>}
      {status === 'INTERRUPTED' && deadline !== null && <ReconnectCountdown key={deadline} deadline={deadline} autoRefresh={autoRefresh} />}
      {replaceable && !ready && beforeDeadline && <p>{STUDIO_TEXT.reconnectNeedsCapture}</p>}
      {publishing && leaving && (
        <ConfirmPanel
          key="leave"
          title={STUDIO_TEXT.confirmLeaveTitle}
          body={STUDIO_TEXT.confirmBody}
          confirm={STUDIO_TEXT.confirmLeave}
          onConfirm={() => blocker.proceed()}
          onKeep={keep}
        />
      )}
      {publishing && confirming === 'stop' && !leaving && (
        <ConfirmPanel key="stop" title={STUDIO_TEXT.confirmStopTitle} body={STUDIO_TEXT.confirmBody} confirm={STUDIO_TEXT.confirmStop} onConfirm={stop} onKeep={keep} />
      )}
      {canEnd && !endingBusy && confirming === 'end' && !leaving && (
        <ConfirmPanel key="end" title={STUDIO_TEXT.confirmEndTitle} body={STUDIO_TEXT.confirmEndBody} confirm={STUDIO_TEXT.confirmEnd} onConfirm={end} onKeep={keep} />
      )}
    </>
  );
}
