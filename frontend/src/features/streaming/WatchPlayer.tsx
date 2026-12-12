import { useCallback, useEffect, useRef, useState } from 'react';
import type { ApiClient } from '../../shared/api/apiClient';
import type { BroadcastStatus } from '../broadcast/broadcastApi';
import { playWithFallback, type AutoplayResult } from './autoplay';
import { createPlaybackSession, type PlaybackSession, type PlaybackState } from './playbackSession';
import styles from './WatchPlayer.module.css';
import { WATCH_TEXT } from './watchText';

type WatchAction = 'reconnect' | 'play' | 'unmute';

/** 방송 상태·연결 상태·자동재생 결과로 안내와 버튼을 정한다. 방송 상태가 먼저다(FE-D127). */
function describe(
  status: BroadcastStatus,
  connection: PlaybackState['kind'],
  checking: boolean,
  autoplay: AutoplayResult | null,
): { message: string; action: WatchAction | null } {
  if (status === 'READY') return { message: WATCH_TEXT.ready, action: null };
  if (status === 'INTERRUPTED') return { message: WATCH_TEXT.interrupted, action: null };
  if (status === 'ENDED') return { message: WATCH_TEXT.ended, action: null };
  switch (connection) {
    case 'waiting':
    case 'connecting':
      return { message: WATCH_TEXT.connecting, action: null };
    case 'manual':
      return { message: WATCH_TEXT.manual, action: 'reconnect' };
    case 'failed':
      return checking ? { message: WATCH_TEXT.checking, action: null } : { message: WATCH_TEXT.failed, action: 'reconnect' };
    case 'connected':
    case 'unstable':
      // 영상이 멈춘 동안에는 직접 재생 안내가 먼저다(FE-D125 (2)). 재생 중이면 불안정 안내가 음소거 안내보다 먼저이고 버튼은 남긴다
      if (autoplay === 'blocked') return { message: WATCH_TEXT.blocked, action: 'play' };
      if (connection === 'unstable') return { message: WATCH_TEXT.unstable, action: autoplay === 'muted' ? 'unmute' : null };
      if (autoplay === 'muted') return { message: WATCH_TEXT.muted, action: 'unmute' };
      return { message: '', action: null };
  }
}

interface WatchPlayerProps {
  client: ApiClient;
  broadcastId: number;
  /** 서버가 준 방송 상태. 시청 연결 상태보다 우선한다(FE-D127). */
  status: BroadcastStatus;
  /** 연결 실패로 요청한 방송 상태 확인이 진행 중인가. */
  checking: boolean;
  /** 연결이 실패하거나 끊겼다. 방송 상태를 1회 확인해야 한다(FE-D126). 렌더링마다 바뀌지 않아야 한다. */
  onConnectionLost: () => void;
}

/** 방송 상세의 시청 영역(FE-D124). 재생·음량·전체 화면은 브라우저 기본 컨트롤을 쓴다. 방송이 바뀌면 화면이 key로 새로 마운트해 쓴다. */
export function WatchPlayer({ client, broadcastId, status, checking, onConnectionLost }: WatchPlayerProps) {
  const [state, setState] = useState<PlaybackState>({ kind: 'waiting' });
  /** 자동재생 결과. 연결 실패와 다르다(FE-D125 (3)). */
  const [autoplay, setAutoplay] = useState<AutoplayResult | null>(null);
  const sessionRef = useRef<PlaybackSession | null>(null);
  const sectionRef = useRef<HTMLElement>(null);
  const videoRef = useRef<HTMLVideoElement>(null);
  const playAttemptRef = useRef<AbortController | null>(null);

  useEffect(() => {
    const session = createPlaybackSession({
      client,
      broadcastId,
      onChange: (next) => {
        setState(next);
        if (next.kind === 'failed') onConnectionLost();
      },
    });
    sessionRef.current = session;
    return () => session.dispose();
  }, [client, broadcastId, onConnectionLost]);

  // 세션을 만드는 effect보다 뒤에 있어야 한다
  useEffect(() => sessionRef.current?.update(status), [status, client, broadcastId, onConnectionLost]);

  const stream = status === 'LIVE' && (state.kind === 'connected' || state.kind === 'unstable') ? state.stream : null;

  const play = useCallback(async () => {
    const video = videoRef.current;
    if (video === null) return;
    playAttemptRef.current?.abort();
    const mine = new AbortController();
    playAttemptRef.current = mine;
    const result = await playWithFallback(video, mine.signal);
    if (result !== 'aborted') setAutoplay(result);
  }, []);

  useEffect(() => {
    const video = videoRef.current;
    if (stream === null || video === null) return;
    video.srcObject = stream;
    void play();
    return () => {
      playAttemptRef.current?.abort();
      video.srcObject = null;
      setAutoplay(null);
    };
  }, [stream, play]);

  /** 기본 컨트롤로 재생하거나 소리를 켰을 때 안내를 실제 상태에 맞춘다. */
  const onPlaying = ({ muted }: HTMLVideoElement) =>
    setAutoplay((current) => (current === 'blocked' || current === 'muted' ? (muted ? 'muted' : 'sound') : current));
  const onVolumeChange = ({ muted }: HTMLVideoElement) =>
    setAutoplay((current) => (current === 'muted' && !muted ? 'sound' : current));

  const { message, action } = describe(status, state.kind, checking, autoplay);

  /** 누른 버튼은 사라지므로 포커스를 시청 영역 안에 남긴다. */
  const act = () => {
    sectionRef.current?.focus();
    if (action === 'reconnect') sessionRef.current?.connect();
    else void play();
  };

  return (
    <section ref={sectionRef} tabIndex={-1} aria-label={WATCH_TEXT.label}>
      {stream !== null && (
        <video
          ref={videoRef}
          className={styles.screen}
          aria-label={WATCH_TEXT.label}
          controls
          playsInline
          onPlaying={(event) => onPlaying(event.currentTarget)}
          onVolumeChange={(event) => onVolumeChange(event.currentTarget)}
        />
      )}
      {/* live region은 연결 상태가 바뀌어도 같은 요소로 두고 문구만 바꾼다(상세 화면의 status와 같은 방식) */}
      <div className={stream === null ? styles.placeholder : styles.notice}>
        <p role="status">{message}</p>
        {action !== null && (
          <button type="button" className={styles.action} onClick={act}>
            {WATCH_TEXT[action]}
          </button>
        )}
      </div>
    </section>
  );
}
