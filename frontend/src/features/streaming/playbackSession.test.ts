import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { ApiClient } from '../../shared/api/apiClient';
import { startPlayback, type MediaConnectionState, type PlaybackOptions, type SessionCleanup } from './mediaConnection';
import { createPlaybackSession, type PlaybackSession, type PlaybackState } from './playbackSession';
import type { StreamPlayback } from './streamingApi';

// FE-T097 (2)~(5): 시청 연결의 시작·실패·정리(FE-D125~FE-D128). 연결은 mediaConnection.test.ts가 검증하므로 여기서는 가짜를 쓴다.
vi.mock('./mediaConnection', () => ({ startPlayback: vi.fn() }));

const LIVE: StreamPlayback = { broadcastId: 5, status: 'LIVE', playbackUrl: 'http://localhost/live/x/whep' };
const STREAM = {} as MediaStream;
const start = vi.mocked(startPlayback);
const request = vi.fn<(options: { path: string; signal?: AbortSignal }) => Promise<StreamPlayback>>();
const client = { request } as unknown as ApiClient;
let closes: ReturnType<typeof vi.fn<() => Promise<SessionCleanup>>>[];
let sessions: PlaybackSession[];

/** index번째(기본 마지막) 연결의 상태 알림을 흉내 낸다. */
const emit = (state: MediaConnectionState, index = -1) => (start.mock.calls.at(index)?.[0] as PlaybackOptions).onStateChange(state);
const flush = () => new Promise((resolve) => setTimeout(resolve));
const fail: MediaConnectionState = { kind: 'failed', failure: { kind: 'connection-failed' } };

function setVisibility(state: DocumentVisibilityState) {
  Object.defineProperty(document, 'visibilityState', { configurable: true, get: () => state });
  document.dispatchEvent(new Event('visibilitychange'));
}

function setup() {
  const states: PlaybackState[] = [];
  const session = createPlaybackSession({ client, broadcastId: 5, onChange: (s) => states.push(s) });
  sessions.push(session);
  return { session, states, kinds: () => states.map((s) => s.kind), last: () => states.at(-1) };
}

async function connected() {
  const t = setup();
  t.session.update('LIVE');
  await flush();
  emit({ kind: 'connected' });
  return t;
}

beforeEach(() => {
  closes = [];
  sessions = [];
  start.mockReset();
  request.mockReset();
  request.mockResolvedValue(LIVE);
  start.mockImplementation(() => {
    const close = vi.fn<() => Promise<SessionCleanup>>(() => Promise.resolve('deleted'));
    closes.push(close);
    return { stream: STREAM, close };
  });
});

afterEach(() => {
  sessions.forEach((s) => s.dispose());
  setVisibility('visible');
});

describe('자동 연결(FE-D125)', () => {
  it('LIVE를 확인하면 재생 정보를 받아 연결한다', async () => {
    const { kinds, last } = await connected();
    expect(request.mock.calls[0]?.[0].path).toBe('/v1/broadcasts/5/stream');
    expect(start.mock.calls[0]?.[0].playbackUrl).toBe(LIVE.playbackUrl);
    expect(kinds()).toEqual(['connecting', 'connected']);
    expect(last()).toEqual({ kind: 'connected', stream: STREAM });
  });

  it('READY에서는 연결하지 않고, LIVE가 되면 연결한다', async () => {
    const { session } = setup();
    session.update('READY');
    await flush();
    expect(request).not.toHaveBeenCalled();
    session.update('LIVE');
    await flush();
    expect(start).toHaveBeenCalledTimes(1);
  });

  it.each(['연결 중', '연결 뒤', '실패 뒤'])('%s에 LIVE를 다시 확인해도 자동으로 또 연결하지 않는다', async (when) => {
    const { session } = setup();
    session.update('LIVE');
    if (when !== '연결 중') await flush();
    if (when === '연결 뒤') emit({ kind: 'connected' });
    if (when === '실패 뒤') emit(fail);
    session.update('LIVE');
    session.update('LIVE');
    await flush();
    expect(request).toHaveBeenCalledTimes(1);
    expect(start).toHaveBeenCalledTimes(1);
  });

  it('INTERRUPTED로 들어왔어도 LIVE가 되면 한 번 자동으로 연결한다(FE-D131 (1))', async () => {
    const { session } = setup();
    session.update('INTERRUPTED');
    session.update('LIVE');
    await flush();
    expect(start).toHaveBeenCalledTimes(1);
  });

  it('탭이 숨어 있으면 자동 연결을 미루고, 탭이 보이면 한 번 연결한다', async () => {
    setVisibility('hidden');
    const { session } = setup();
    session.update('LIVE');
    session.update('LIVE');
    await flush();
    expect(request).not.toHaveBeenCalled();
    setVisibility('visible');
    setVisibility('hidden');
    setVisibility('visible');
    await flush();
    expect(start).toHaveBeenCalledTimes(1);
  });

  it('숨은 탭에서 미뤄 둔 사이 방송이 끝나면 탭이 보여도 연결하지 않는다', async () => {
    setVisibility('hidden');
    const { session } = setup();
    session.update('LIVE');
    session.update('ENDED');
    setVisibility('visible');
    await flush();
    expect(request).not.toHaveBeenCalled();
  });
});

describe('연결 실패와 수동 다시 연결(FE-D126)', () => {
  it('재생 정보 조회가 실패하면 failed이고 다시 보내지 않는다', async () => {
    request.mockRejectedValue(new Error('오류'));
    const { session, last } = setup();
    session.update('LIVE');
    await flush();
    expect(last()).toEqual({ kind: 'failed' });
    expect(request).toHaveBeenCalledTimes(1);
    expect(start).not.toHaveBeenCalled();
  });

  it.each<StreamPlayback>([
    { broadcastId: 5, status: 'ENDED', playbackUrl: null },
    { broadcastId: 5, status: 'INTERRUPTED', playbackUrl: LIVE.playbackUrl },
  ])('재생 정보가 $status 상태면 연결하지 않고 failed다', async (playback) => {
    request.mockResolvedValue(playback);
    const { session, last } = setup();
    session.update('LIVE');
    await flush();
    expect(start).not.toHaveBeenCalled();
    expect(last()).toEqual({ kind: 'failed' });
  });

  it('연결을 시작하지 못하고 던져도 failed다', async () => {
    start.mockImplementation(() => {
      throw new Error('WebRTC 없음');
    });
    const { session, last } = setup();
    session.update('LIVE');
    await flush();
    expect(last()).toEqual({ kind: 'failed' });
  });

  it('일시적 끊김은 unstable이고 영상을 유지하며, 복구되면 connected다', async () => {
    const { last } = await connected();
    emit({ kind: 'disconnected' });
    expect(last()).toEqual({ kind: 'unstable', stream: STREAM });
    emit({ kind: 'connected' });
    expect(last()).toEqual({ kind: 'connected', stream: STREAM });
    expect(closes[0]).not.toHaveBeenCalled();
  });

  it('실패 뒤 connect를 여러 번 불러도 새 연결은 하나다', async () => {
    const { session, kinds } = await connected();
    emit(fail);
    session.connect();
    session.connect();
    await flush();
    session.connect();
    emit({ kind: 'connected' });
    session.connect();
    await flush();
    expect(start).toHaveBeenCalledTimes(2);
    expect(kinds()).toEqual(['connecting', 'connected', 'failed', 'connecting', 'connected']);
  });

  it('다시 연결한 뒤 이전 연결의 늦은 알림은 무시한다', async () => {
    const { session, kinds } = await connected();
    emit(fail);
    session.connect();
    await flush();
    emit({ kind: 'connected' }, 0);
    emit(fail, 0);
    expect(kinds()).toEqual(['connecting', 'connected', 'failed', 'connecting']);
  });

  it.each(['READY', 'INTERRUPTED', 'ENDED'] as const)('%s면 connect를 불러도 연결하지 않는다', async (status) => {
    const { session } = setup();
    session.update(status);
    session.connect();
    await flush();
    expect(request).not.toHaveBeenCalled();
  });
});

describe('방송 상태에 따른 정리(FE-D127)', () => {
  it.each(['INTERRUPTED', 'ENDED'] as const)('%s면 연결을 한 번 닫고 이전 알림을 무시한다', async (status) => {
    const { session, last } = await connected();
    session.update(status);
    session.update(status);
    expect(closes[0]).toHaveBeenCalledTimes(1);
    emit({ kind: 'closed' });
    emit({ kind: 'connected' });
    expect(last()).toEqual({ kind: 'manual' });
  });

  it('INTERRUPTED에서 LIVE로 돌아오면 이전 연결을 닫은 뒤 한 번 자동으로 연결한다(FE-D131)', async () => {
    const { session } = await connected();
    session.update('INTERRUPTED');
    expect(closes[0]).toHaveBeenCalledTimes(1);
    session.update('LIVE');
    session.update('LIVE');
    await flush();
    expect(start).toHaveBeenCalledTimes(2);
  });

  it('자동 복구가 실패하면 다시 시도하지 않고, 다음 전이에서는 다시 한 번 자동으로 연결한다', async () => {
    const { session, last } = await connected();
    session.update('INTERRUPTED');
    session.update('LIVE');
    await flush();
    emit(fail);
    session.update('LIVE');
    await flush();
    expect(start).toHaveBeenCalledTimes(2);
    expect(last()).toEqual({ kind: 'failed' });
    session.update('INTERRUPTED');
    session.update('LIVE');
    await flush();
    expect(start).toHaveBeenCalledTimes(3);
  });

  it('숨은 탭에서 LIVE 복귀를 받으면 탭이 보일 때까지 미루고, 그사이 끝나면 연결하지 않는다', async () => {
    const { session } = await connected();
    session.update('INTERRUPTED');
    setVisibility('hidden');
    session.update('LIVE');
    await flush();
    expect(start).toHaveBeenCalledTimes(1);
    session.update('ENDED');
    setVisibility('visible');
    await flush();
    expect(start).toHaveBeenCalledTimes(1);
  });

  it('숨은 탭에서 미뤄 둔 복구는 탭이 보이면 한 번 연결한다', async () => {
    const { session } = await connected();
    session.update('INTERRUPTED');
    setVisibility('hidden');
    session.update('LIVE');
    setVisibility('visible');
    setVisibility('visible');
    await flush();
    expect(start).toHaveBeenCalledTimes(2);
  });

  it('자동 복구 대기 중 화면을 떠나면 연결하지 않는다', async () => {
    const { session } = await connected();
    session.update('INTERRUPTED');
    setVisibility('hidden');
    session.update('LIVE');
    session.dispose();
    setVisibility('visible');
    await flush();
    expect(start).toHaveBeenCalledTimes(1);
  });

  it.each(['INTERRUPTED', 'ENDED'] as const)('재생 정보를 기다리는 중 %s가 되면 요청을 취소하고 늦은 응답으로 연결하지 않는다', async (status) => {
    let resolve!: (playback: StreamPlayback) => void;
    request.mockImplementation(() => new Promise((r) => (resolve = r)));
    const { session, last } = setup();
    session.update('LIVE');
    session.update(status);
    expect(request.mock.calls[0]?.[0].signal?.aborted).toBe(true);
    resolve(LIVE);
    await flush();
    expect(start).not.toHaveBeenCalled();
    expect(last()).toEqual({ kind: 'manual' });
  });

  it('실패한 뒤 INTERRUPTED가 되면 실패 상태를 지운다', async () => {
    const { session, last } = await connected();
    emit(fail);
    session.update('INTERRUPTED');
    expect(last()).toEqual({ kind: 'manual' });
  });
});

describe('숨은 탭과 화면 이탈(FE-D127·FE-D128)', () => {
  it('연결된 뒤 탭이 숨거나 다시 보여도 연결을 그대로 둔다', async () => {
    await connected();
    setVisibility('hidden');
    setVisibility('visible');
    await flush();
    expect(closes[0]).not.toHaveBeenCalled();
    expect(start).toHaveBeenCalledTimes(1);
  });

  it('화면을 떠나면 연결을 닫고 더 알리지 않으며 다시 연결하지 않는다', async () => {
    const { session, kinds } = await connected();
    session.dispose();
    emit({ kind: 'disconnected' });
    session.update('LIVE');
    session.connect();
    setVisibility('visible');
    await flush();
    expect(closes[0]).toHaveBeenCalledTimes(1);
    expect(start).toHaveBeenCalledTimes(1);
    expect(kinds()).toEqual(['connecting', 'connected']);
  });

  it('재생 정보를 기다리는 중 화면을 떠나면 늦은 응답으로 연결하지 않는다', async () => {
    const { session, kinds } = setup();
    session.update('LIVE');
    session.dispose();
    await flush();
    expect(start).not.toHaveBeenCalled();
    expect(kinds()).toEqual(['connecting']);
  });
});
