import { useEffect, useEffectEvent, useId, useRef, useState } from 'react';
import type { ApiClient } from '../../shared/api/apiClient';
import { waitUntil } from '../../shared/time/deadline';
import { parseIsoInstant } from '../../shared/time/isoInstant';
import formStyles from '../../shared/ui/AuthForm.module.css';
import { fetchPlaybackUrl, type Recording } from './recordingApi';
import styles from './Recording.module.css';
import { RECORDING_TEXT, REPLAY_TEXT } from './recordingText';
import { startReplay, type Playhead, type Replay, type ReplayState } from './replayPlayback';

const RATES = [0.5, 0.75, 1, 1.25, 1.5, 1.75, 2];

/**
 * 다시보기 영상(FE-D248 (3)). 브라우저 기본 컨트롤에 배속 선택을 더한다. 재생 URL의 발급·교체·복구는 replayPlayback이 맡고
 * 이 컴포넌트는 상태만 보인다. 영상마다 새로 마운트한다(호출하는 쪽의 key).
 */
export function ReplayPlayer({ client, recording, onPlayhead }: { client: ApiClient; recording: Recording; onPlayhead: (playhead: Playhead) => void }) {
  const { id, expiresAt } = recording;
  const videoRef = useRef<HTMLVideoElement>(null);
  const replayRef = useRef<Replay | null>(null);
  const rateId = useId();
  const [state, setState] = useState<ReplayState>({ kind: 'loading' });
  const [rate, setRate] = useState(1);
  const notifyPlayhead = useEffectEvent(onPlayhead);

  useEffect(() => {
    const video = videoRef.current;
    if (video === null) return;
    const replay = startReplay({
      video,
      issueUrl: (signal) => fetchPlaybackUrl(client, id, signal),
      recordingExpiresAt: parseIsoInstant(expiresAt, 'expiresAt'),
      onState: setState,
      onPlayhead: (playhead) => notifyPlayhead(playhead),
    });
    replayRef.current = replay;
    return () => replay.dispose();
  }, [client, id, expiresAt]);

  const gone = state.kind === 'gone';
  const rates = RATES.includes(rate) ? RATES : [...RATES, rate].sort((a, b) => a - b);
  return (
    <>
      <video
        ref={videoRef}
        className={styles.video}
        aria-label={REPLAY_TEXT.video}
        controls
        playsInline
        preload="metadata"
        hidden={gone}
        onRateChange={(event) => setRate(event.currentTarget.playbackRate)}
      />
      <p role="status">{state.kind === 'loading' || state.kind === 'recovering' ? REPLAY_TEXT[state.kind] : ''}</p>
      {gone && <p role="alert">{RECORDING_TEXT.notFound}</p>}
      {state.kind === 'failed' && <ReplayFailure key={state.retryAt} retryAt={state.retryAt} onRetry={() => replayRef.current?.retry()} />}
      {!gone && (
        <div className={styles.controls}>
          <label htmlFor={rateId}>{REPLAY_TEXT.rate}</label>
          <select
            id={rateId}
            className={styles.rate}
            value={rate}
            onChange={(event) => {
              const next = Number(event.target.value);
              if (videoRef.current !== null) videoRef.current.playbackRate = next;
              setRate(next);
            }}
          >
            {rates.map((value) => (
              <option key={value} value={value}>
                {REPLAY_TEXT.rateValue(value)}
              </option>
            ))}
          </select>
        </div>
      )}
    </>
  );
}

/** 자동 복구가 끝난 뒤의 다시 시도. 서버가 요청한 대기 시간이 지나야 누를 수 있다(FE-D250 (3)). */
function ReplayFailure({ retryAt, onRetry }: { retryAt: number | null; onRetry: () => void }) {
  const [waiting, setWaiting] = useState(retryAt !== null);
  useEffect(() => (retryAt === null ? undefined : waitUntil(retryAt, () => setWaiting(false))), [retryAt]);
  return (
    <div role="alert">
      <p>
        {REPLAY_TEXT.failed}
        {waiting && ` ${REPLAY_TEXT.waiting}`}
      </p>
      <button type="button" className={formStyles.secondary} aria-disabled={waiting} onClick={() => !waiting && onRetry()}>
        {RECORDING_TEXT.retry}
      </button>
    </div>
  );
}
