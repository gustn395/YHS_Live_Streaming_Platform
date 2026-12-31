import { isApiError } from '../../shared/api/apiError';
import { waitUntil } from '../../shared/time/deadline';
import { isRecordingMissing, type PlaybackUrl } from './recordingApi';

export type ReplayState =
  /** 첫 재생 URL을 기다린다. */
  | { kind: 'loading' }
  | { kind: 'ready' }
  /** 만료되거나 실패한 URL을 바꾸는 중이다. */
  | { kind: 'recovering' }
  /** 자동 복구를 다 썼다. 사용자의 다시 시도를 기다린다. retryAt(ms) 전에는 보내지 않는다. */
  | { kind: 'failed'; retryAt: number | null }
  /** 볼 수 없음이 확정됐다. */
  | { kind: 'gone' };

/** 재생 위치. 채팅처럼 영상을 따라가는 화면이 쓴다. */
export interface Playhead {
  /** 영상 위치(초). 끝까지 재생했으면 무한대다. 마지막 프레임의 위치가 영상 길이에 조금 못 미칠 수 있다. */
  seconds: number;
  rate: number;
  /** 사용자가 탐색했는지. URL 교체로 위치를 되돌리는 탐색은 알리지 않는다(FE-D254 (6)). */
  seek: boolean;
}

/** 제어기가 쓰는 `<video>`의 일부. */
export type ReplayVideo = Pick<
  HTMLVideoElement,
  'src' | 'currentTime' | 'playbackRate' | 'defaultPlaybackRate' | 'paused' | 'seeking' | 'readyState' | 'play' | 'pause' | 'load' | 'removeAttribute' | 'addEventListener' | 'removeEventListener'
> & { readonly error: unknown };

export interface ReplayOptions {
  video: ReplayVideo;
  issueUrl: (signal: AbortSignal) => Promise<PlaybackUrl>;
  /** 다시보기 만료 시각(ms). 재생 URL은 이 시각을 넘지 못한다. */
  recordingExpiresAt: number;
  onState: (state: ReplayState) => void;
  onPlayhead?: (playhead: Playhead) => void;
}

export interface Replay {
  retry: () => void;
  dispose: () => void;
}

/** 만료 전에 미리 바꾸는 여유(FE-D249 (1)). */
const REFRESH_BEFORE_MS = 5 * 60_000;
/** 같은 URL의 선제 갱신 최대 횟수(FE-D249 (3)). */
const MAX_REFRESHES = 2;
/** Retry-After가 없을 때의 재시도 간격과, 자동으로 기다리는 최대 시간(FE-D250 (3)). */
const RETRY_DELAY_MS = 2_000;
const MAX_AUTO_WAIT_MS = 30_000;
/** 이만큼 이어서 재생되면 복구에 성공한 것으로 본다(FE-D250 (2)). */
const HEALTHY_SECONDS = 5;
/**
 * 만료가 이만큼도 늦어지지 않으면 늘릴 수 없는 것으로 본다. Backend는 녹화 만료를 넘지 않게 1초를 빼고 초 단위로 버리므로
 * 녹화 만료에 맞춘 URL도 그보다 최대 3초 이르다.
 */
const MIN_GAIN_MS = 5_000;
/**
 * 재생 실패 뒤 이 안에 온 첫 일시정지는 브라우저가 한 것으로 본다. pause 이벤트에는 누가 멈췄는지가 없어 시간으로 추정한다.
 * 실측은 약 1ms이고, 이벤트 처리가 밀릴 때를 위해 여유를 둔 값이다. 실패 뒤 다시 재생했다면 그 뒤의 일시정지는 사용자의 것이 분명하므로 추정하지 않는다.
 */
const AUTO_PAUSE_MS = 500;
/** 되돌린 위치와 이만큼(초) 안에서 다르면 URL 교체에 따른 내부 탐색이다. 브라우저가 위치를 조금 바꿔 알릴 수 있어 정확히 비교하지 않는다. */
const RESTORE_SLACK_SECONDS = 0.25;

/** 예약됐거나 응답을 기다리는 발급 하나. */
interface Job {
  /** 지금 재생에 필요한 발급인지. false면 선제 갱신이라 실패해도 화면에 알리지 않는다. */
  needed: boolean;
  /** 선제 갱신으로 시작했는지. 이 실패는 복구 횟수로 세지 않는다. */
  refresh: boolean;
  /** 예약이면 예약 취소, 보낸 뒤면 요청 취소. */
  cancel: () => void;
  sent: boolean;
}

/**
 * 다시보기 영상 하나의 재생 URL 발급·교체·실패 복구(FE-D249, FE-D250). 화면이 바뀌면 dispose하고 새로 시작한다.
 *
 * - 타이머·탭 복귀·만료 뒤 조작·재생 오류·수동 재시도는 모두 `ask`를 거친다. 발급은 `job` 하나뿐이고 `Retry-After`(`notBefore`)는 `run`이 지킨다.
 * - 교체 중 상태를 따로 기억하지 않는다. src를 바꾼 직후 위치·배속·재생 여부를 `<video>`에 바로 되돌려 두므로,
 *   그 뒤 사용자가 바꾼 값이 그대로 남는다. 메타데이터 전의 currentTime은 표준에 따라 시작 위치로 쓰인다.
 *   예외는 재생 실패다. Chromium은 실패하면 스스로 일시정지하므로 이어서 재생할지를 `resume`에 남긴다.
 * - 이전 주소의 미디어 이벤트는 이벤트가 아니라 지금 `<video>`의 값으로 거른다. src를 바꾸면 곧바로 error는 null, readyState는 0이 된다.
 */
export function startReplay({ video, issueUrl, recordingExpiresAt, onState, onPlayhead }: ReplayOptions): Replay {
  let state: ReplayState = { kind: 'loading' };
  let current: { expiresAt: number; refreshAt: number | null } | null = null;
  let job: Job | null = null;
  let notBefore = 0;
  let refreshes = 0;
  let recoveryUsed = false;
  let cancelRefreshTimer = () => {};
  let disposed = false;
  /** 탐색 없이 이어서 재생한 영상 길이(초)와 마지막으로 본 위치. */
  let played = 0;
  let lastTime: number | null = null;
  /** 재생하다 실패해 브라우저가 멈췄는지와 실패를 알린 시각. 그 뒤 사용자가 멈추면 지운다. */
  let resume = false;
  let failedAt: number | null = null;
  /** 교체하며 되돌린 위치(초). 새 영상이 그 위치에서 준비되거나, 실패하거나, 다시 교체하면 지운다. 있는 동안은 재생 위치를 알리지 않는다. */
  let restoring: number | null = null;
  /** 밖에서 아는 위치(초). 마지막으로 알렸거나 교체하며 되돌린 위치다. */
  let known = 0;

  const setState = (next: ReplayState) => {
    state = next;
    onState(next);
  };
  const stopped = () => disposed || state.kind === 'gone' || state.kind === 'failed';
  const expired = () => current !== null && Date.now() >= current.expiresAt;
  const tell = (seek: boolean, seconds = video.currentTime) => {
    known = video.currentTime;
    onPlayhead?.({ seconds, rate: video.playbackRate, seek });
  };
  /** 교체나 탐색을 하는 중이 아닐 때만 재생으로 알린다. 아니면 옮긴 위치까지 재생한 것으로 잘못 알릴 수 있다. */
  const tellPlaying = () => {
    if (restoring === null && video.readyState > 0 && !video.seeking) tell(false);
  };
  /** 교체가 끝났다. 그동안 사용자가 옮겼으면 그 위치의 탐색으로 알린다. */
  const settleRestore = () => {
    const restored = restoring;
    restoring = null;
    if (restored !== null && Math.abs(video.currentTime - restored) > RESTORE_SLACK_SECONDS) tell(true);
  };
  const cancelJob = () => {
    job?.cancel();
    job = null;
  };

  function fail() {
    cancelJob();
    setState({ kind: 'failed', retryAt: notBefore > Date.now() ? notBefore : null });
  }

  /** 발급을 보낸다. earliest와 Retry-After가 지나지 않았으면 예약한다. */
  function run(needed: boolean, earliest = 0) {
    const now = Date.now();
    const at = Math.max(earliest, notBefore);
    if (at <= now) return send(needed);
    if (needed && at - now > MAX_AUTO_WAIT_MS) return fail();
    const mine: Job = { needed, refresh: !needed, sent: false, cancel: () => {} };
    job = mine;
    // 그 사이 시각이 지났으면 waitUntil이 곧바로 보내 job이 바뀐다. 먼저 넣어 두어 보낸 발급을 덮어쓰지 않는다
    mine.cancel = waitUntil(at, () => send(needed));
  }

  function send(needed: boolean) {
    const abort = new AbortController();
    const mine: Job = { needed, refresh: !needed, sent: true, cancel: () => abort.abort() };
    job = mine;
    issueUrl(abort.signal).then(
      (issued) => {
        if (job !== mine) return;
        job = null;
        // 녹화 만료로 더 늘릴 수 없었다. 지금 URL로 재생할 수 있으면 바꾸지 않는다
        if (!mine.needed && current !== null && issued.expiresAt - current.expiresAt < MIN_GAIN_MS) refreshes = MAX_REFRESHES;
        else replace(issued);
      },
      (error: unknown) => {
        if (job !== mine) return;
        job = null;
        onIssueFailure(mine, error);
      },
    );
  }

  function onIssueFailure({ needed, refresh }: Job, error: unknown) {
    if (isRecordingMissing(error)) {
      cancelRefreshTimer();
      clearVideo();
      setState({ kind: 'gone' });
      return;
    }
    const retryAfter = isApiError(error) && error.failure.kind === 'http' ? error.failure.retryAfterSeconds : undefined;
    if (retryAfter !== undefined) notBefore = Date.now() + retryAfter * 1000;
    const next = Date.now() + RETRY_DELAY_MS;
    if (refresh) {
      refreshes += 1;
      if (needed || refreshes < MAX_REFRESHES) run(needed, retryAfter === undefined ? next : 0);
    } else if (recoveryUsed) {
      fail();
    } else {
      recoveryUsed = true;
      run(true, retryAfter === undefined ? next : 0);
    }
  }

  /** 발급이 필요한 일이 생겼다. 이미 예약하거나 보낸 발급이 있으면 겹쳐 보내지 않는다. */
  function ask(needed: boolean, earliest = 0) {
    if (stopped() || (job !== null && (job.needed || !needed))) return;
    if (needed && current !== null) setState({ kind: 'recovering' });
    if (job?.sent === true) {
      // 보낸 선제 갱신의 결과를 함께 쓴다
      job.needed = true;
      return;
    }
    cancelJob();
    run(needed, earliest);
  }

  /** 만료됐거나 만료 5분 전이면 바꾼다. */
  function checkExpiry() {
    if (current === null) return;
    if (expired()) ask(true);
    else if (current.refreshAt !== null && Date.now() >= current.refreshAt && refreshes < MAX_REFRESHES) ask(false);
  }

  function replace({ url, expiresAt }: PlaybackUrl) {
    settleRestore();
    const { currentTime, playbackRate } = video;
    // seeking 이벤트 없이 옮겨진 탐색이다. 메타데이터가 없으면 이벤트가 없고, 아직 오지 않은 이벤트는 src를 바꾸면 사라진다
    if ((video.seeking || video.readyState === 0) && Math.abs(currentTime - known) > RESTORE_SLACK_SECONDS) tell(true);
    const playing = resume || !video.paused;
    resume = false;
    failedAt = null;
    video.defaultPlaybackRate = playbackRate;
    video.src = url;
    video.currentTime = currentTime;
    restoring = currentTime;
    known = currentTime;
    // 재생이 막히거나 곧바로 일시정지돼 거부되면 멈춘 상태로 둔다. 영상 오류는 error 이벤트가 알린다
    if (playing) video.play().catch(() => {});

    const now = Date.now();
    const refreshAt = expiresAt - REFRESH_BEFORE_MS;
    current = {
      // 받자마자 만료로 보이면 기기 시계를 믿을 수 없다. 만료를 추측하지 않고 재생 실패로만 판단한다
      expiresAt: expiresAt > now ? expiresAt : Number.POSITIVE_INFINITY,
      refreshAt: refreshAt > now && recordingExpiresAt - expiresAt >= MIN_GAIN_MS ? refreshAt : null,
    };
    refreshes = 0;
    restartRun();
    cancelRefreshTimer();
    cancelRefreshTimer = current.refreshAt === null ? () => {} : waitUntil(current.refreshAt, checkExpiry);
    setState({ kind: 'ready' });
  }

  function clearVideo() {
    restoring = null;
    video.pause();
    video.removeAttribute('src');
    video.load();
  }

  function restartRun() {
    played = 0;
    lastTime = null;
  }

  const onUse = () => {
    if (expired()) ask(true);
  };
  const onSeeking = () => {
    if (restoring === null) tell(true);
    else settleRestore();
    restartRun();
    onUse();
  };
  const onSettled = () => {
    lastTime = video.currentTime;
  };
  /** 지금 URL이 살아 있는지. 실패했거나 만료된 URL로 받아 둔 영상이 더 재생되는 것은 복구가 아니다. */
  const alive = () => video.readyState > 0 && video.error === null && !expired();
  const onProgress = () => {
    tellPlaying();
    if (!alive() || video.seeking) return;
    if (lastTime !== null) played += Math.max(0, video.currentTime - lastTime);
    lastTime = video.currentTime;
    if (played >= HEALTHY_SECONDS) recoveryUsed = false;
  };
  const onEnded = () => {
    // 끝까지 이어서 재생했다. 끝으로 건너뛴 경우는 재생한 길이가 0이다
    if (alive() && played > 0) recoveryUsed = false;
    tell(false, Number.POSITIVE_INFINITY);
  };
  const onPlay = () => {
    // 브라우저의 일시정지는 이미 끝났다
    if (failedAt !== null) failedAt = Number.NEGATIVE_INFINITY;
    onUse();
  };
  const onPause = () => {
    resume = video.error !== null && (failedAt === null || Date.now() - failedAt < AUTO_PAUSE_MS);
  };
  const onError = () => {
    if (video.error === null) return;
    settleRestore();
    failedAt = Date.now();
    resume ||= !video.paused;
    if (current === null || stopped() || job?.needed === true) return;
    if (recoveryUsed) return fail();
    recoveryUsed = true;
    ask(true, expired() ? 0 : Date.now() + RETRY_DELAY_MS);
  };
  const onVisibility = () => {
    if (document.visibilityState === 'visible') checkExpiry();
  };

  const listeners: [string, () => void][] = [
    ['play', onPlay],
    ['pause', onPause],
    ['seeking', onSeeking],
    ['seeked', onSettled],
    ['loadedmetadata', onSettled],
    ['loadeddata', settleRestore],
    ['ratechange', tellPlaying],
    ['timeupdate', onProgress],
    ['ended', onEnded],
    ['error', onError],
  ];
  for (const [type, listener] of listeners) video.addEventListener(type, listener);
  document.addEventListener('visibilitychange', onVisibility);
  onState(state);
  ask(true);

  return {
    retry() {
      if (state.kind !== 'failed' || (state.retryAt !== null && Date.now() < state.retryAt)) return;
      recoveryUsed = true;
      setState({ kind: 'recovering' });
      run(true);
    },
    dispose() {
      if (disposed) return;
      disposed = true;
      cancelJob();
      cancelRefreshTimer();
      for (const [type, listener] of listeners) video.removeEventListener(type, listener);
      document.removeEventListener('visibilitychange', onVisibility);
      clearVideo();
    },
  };
}
