import { beforeEach, describe, expect, it, vi } from 'vitest';
import type { ApiClient } from '../../shared/api/apiClient';
import { deferred } from '../../test/fakeMedia';
import { startPublish, type MediaConnectionState, type PublishOptions, type SessionCleanup } from './mediaConnection';
import { createPublisher, isPublishing, type PublishState } from './publisher';
import type { PreparedStream } from './streamingApi';

// FE-T093: 송출 시작·중단(FE-D114, FE-D117). 연결은 mediaConnection.test.ts가 검증하므로 여기서는 가짜를 쓴다.
vi.mock('./mediaConnection', () => ({ startPublish: vi.fn() }));

const PREPARED: PreparedStream = {
  broadcastId: 5,
  streamSessionId: '3f2b8c1e-7a4d-4e5f-9b6a-1c2d3e4f5a6b',
  publishUrl: 'http://localhost/live/x/whip',
  publishCredential: 'secret',
  credentialExpiresAt: '2026-12-11T00:00:00Z',
};
const STREAM = {} as MediaStream;
const start = vi.mocked(startPublish);
const request = vi.fn<(options: { path: string; signal?: AbortSignal }) => Promise<PreparedStream>>();
const client = { request } as unknown as ApiClient;
const close = vi.fn<() => Promise<SessionCleanup>>();
const replaceVideoTrack = vi.fn<(track: MediaStreamTrack) => Promise<void>>();

/** index번째(기본 마지막) 연결의 상태 알림을 흉내 낸다. */
const emit = (state: MediaConnectionState, index = -1) => (start.mock.calls.at(index)?.[0] as PublishOptions).onStateChange(state);

/** index번째(기본 마지막) 연결이 실제 송출 코덱을 확인한 것을 흉내 낸다. */
const emitCodec = (mimeType: string, index = -1) => (start.mock.calls.at(index)?.[0] as PublishOptions).onVideoCodec(mimeType);

function setup() {
  const states: PublishState[] = [];
  const codecs: (string | null)[] = [];
  const publisher = createPublisher({ client, broadcastId: 5, onChange: (s) => states.push(s), onVideoCodec: (c) => codecs.push(c) });
  return { publisher, states, codec: () => codecs.at(-1) ?? null, kinds: () => states.map((s) => s.kind), last: () => states.at(-1) };
}

beforeEach(() => {
  start.mockReset();
  request.mockReset();
  close.mockReset();
  replaceVideoTrack.mockReset();
  request.mockResolvedValue(PREPARED);
  close.mockResolvedValue('deleted');
  replaceVideoTrack.mockResolvedValue(undefined);
  start.mockImplementation(() => ({ close, replaceVideoTrack }));
});

describe('시작', () => {
  it('송출 준비를 받은 뒤 그 자격증명으로 연결한다', async () => {
    const { publisher, kinds } = setup();
    await publisher.start(STREAM);
    expect(request.mock.calls[0]?.[0].path).toBe('/v1/broadcasts/5/start');
    expect(start.mock.calls[0]?.[0]).toMatchObject({ publishUrl: PREPARED.publishUrl, credential: 'secret', stream: STREAM });
    emit({ kind: 'connected' });
    expect(kinds()).toEqual(['preparing', 'connecting', 'connected']);
  });

  it('준비·연결·송출 중에 다시 시작해도 요청은 한 번이다', async () => {
    const { publisher } = setup();
    const first = publisher.start(STREAM);
    await publisher.start(STREAM);
    await first;
    await publisher.start(STREAM);
    emit({ kind: 'connected' });
    await publisher.start(STREAM);
    expect(request).toHaveBeenCalledTimes(1);
    expect(start).toHaveBeenCalledTimes(1);
  });

  it('송출 준비가 실패하면 연결하지 않고 오류를 알리며, 다시 시작할 수 있다', async () => {
    const error = new Error('거부');
    request.mockRejectedValueOnce(error);
    const { publisher, last } = setup();
    await publisher.start(STREAM);
    expect(last()).toEqual({ kind: 'failed', error });
    expect(start).not.toHaveBeenCalled();
    await publisher.start(STREAM);
    expect(start).toHaveBeenCalledTimes(1);
  });

  it('연결이 실패하면 알리기만 하고 자동으로 다시 시작하지 않는다', async () => {
    const { publisher, last } = setup();
    await publisher.start(STREAM);
    emit({ kind: 'failed', failure: { kind: 'timeout' } });
    expect(last()).toMatchObject({ kind: 'failed', error: { failure: { kind: 'timeout' } } });
    expect(request).toHaveBeenCalledTimes(1);
  });

  it('일시적 끊김은 송출 중으로 본다', async () => {
    const { publisher, last } = setup();
    await publisher.start(STREAM);
    emit({ kind: 'disconnected' });
    expect(last()).toEqual({ kind: 'disconnected' });
    expect(isPublishing({ kind: 'disconnected' })).toBe(true);
  });
});

describe('중단', () => {
  it('연결을 닫고 서버 정리 결과를 알린다', async () => {
    const { publisher, last } = setup();
    await publisher.start(STREAM);
    close.mockResolvedValueOnce('delete-failed');
    publisher.stop();
    expect(last()).toEqual({ kind: 'stopped', cleanup: null });
    await vi.waitFor(() => expect(last()).toEqual({ kind: 'stopped', cleanup: 'delete-failed' }));
    publisher.stop();
    expect(close).toHaveBeenCalledTimes(1);
  });

  it('송출 준비 중에 중단하면 요청을 취소하고 늦은 응답으로 연결하지 않는다', async () => {
    const pending = deferred<PreparedStream>();
    request.mockReturnValueOnce(pending.promise);
    const { publisher, last } = setup();
    const started = publisher.start(STREAM);
    publisher.stop();
    expect(request.mock.calls[0]?.[0].signal?.aborted).toBe(true);
    pending.resolve(PREPARED);
    await started;
    expect(start).not.toHaveBeenCalled();
    expect(last()?.kind).toBe('stopped');
  });

  it('중단한 뒤 다시 시작하면 옛 연결의 늦은 알림과 정리 결과는 무시한다', async () => {
    const cleanup = deferred<SessionCleanup>();
    close.mockReturnValueOnce(cleanup.promise);
    const { publisher, last } = setup();
    await publisher.start(STREAM);
    publisher.stop();
    await publisher.start(STREAM);
    emit({ kind: 'connected' });
    emit({ kind: 'closed' }, 0);
    cleanup.resolve('deleted');
    await cleanup.promise;
    await Promise.resolve();
    expect(last()).toEqual({ kind: 'connected' });
  });

  it('시작한 적이 없으면 아무것도 하지 않는다', () => {
    const { publisher, states } = setup();
    publisher.stop();
    expect(states).toEqual([]);
  });
});

describe('영상 교체', () => {
  it('지금 연결의 영상을 바꾸고, 연결이 없으면 거부한다', async () => {
    const track = {} as MediaStreamTrack;
    const { publisher } = setup();
    await expect(publisher.replaceVideoTrack(track)).rejects.toThrow();
    await publisher.start(STREAM);
    await publisher.replaceVideoTrack(track);
    expect(replaceVideoTrack).toHaveBeenCalledWith(track);
  });
});

// FE-T100 (2)·(4): 재연결(FE-D130)과 종료 중 재연결 취소(FE-D132 (5)).
describe('재연결', () => {
  it('실패한 뒤 재연결 API로 새 자격증명을 받아 새 연결을 만든다', async () => {
    const { publisher, kinds } = setup();
    await publisher.start(STREAM);
    emit({ kind: 'failed', failure: { kind: 'timeout' } });
    request.mockResolvedValueOnce({ ...PREPARED, publishCredential: 'fresh' });
    await publisher.reconnect(STREAM);
    expect(request.mock.calls[1]?.[0].path).toBe('/v1/broadcasts/5/reconnect');
    expect(start).toHaveBeenCalledTimes(2);
    expect(start.mock.calls[1]?.[0]).toMatchObject({ credential: 'fresh', stream: STREAM });
    emit({ kind: 'connected' });
    expect(kinds().slice(-3)).toEqual(['preparing', 'connecting', 'connected']);
  });

  it('남아 있는 이전 연결을 먼저 닫고 새 연결을 만든다', async () => {
    const { publisher } = setup();
    await publisher.start(STREAM);
    publisher.stop();
    await publisher.reconnect(STREAM);
    expect(close).toHaveBeenCalledTimes(1);
    expect(close.mock.invocationCallOrder[0]).toBeLessThan(start.mock.invocationCallOrder[1] ?? 0);
  });

  it('재연결 중이나 송출 중에는 다시 요청하지 않는다', async () => {
    const { publisher } = setup();
    const first = publisher.reconnect(STREAM);
    await publisher.reconnect(STREAM);
    await first;
    await publisher.reconnect(STREAM);
    expect(request).toHaveBeenCalledTimes(1);
  });

  it('끊긴 채 남은 연결은 재연결이 닫고 교체한다. 처음 시작은 여전히 막는다', async () => {
    const { publisher, last } = setup();
    await publisher.start(STREAM);
    emit({ kind: 'disconnected' });
    await publisher.start(STREAM);
    expect(request).toHaveBeenCalledTimes(1);
    await publisher.reconnect(STREAM);
    expect(close).toHaveBeenCalledTimes(1);
    expect(close.mock.invocationCallOrder[0]).toBeLessThan(start.mock.invocationCallOrder[1] ?? 0);
    expect(request.mock.calls[1]?.[0].path).toBe('/v1/broadcasts/5/reconnect');
    emit({ kind: 'failed', failure: { kind: 'timeout' } }, 0);
    emit({ kind: 'connected' });
    expect(last()).toEqual({ kind: 'connected' });
  });

  it('재연결 API가 실패하면 오류를 알리고 다시 시도할 수 있다', async () => {
    const error = new Error('만료');
    request.mockRejectedValueOnce(error);
    const { publisher, last } = setup();
    await publisher.reconnect(STREAM);
    expect(last()).toEqual({ kind: 'failed', error });
    await publisher.reconnect(STREAM);
    expect(start).toHaveBeenCalledTimes(1);
  });

  it('이전 연결의 늦은 알림은 새 연결 상태를 바꾸지 않는다', async () => {
    const { publisher, last } = setup();
    await publisher.start(STREAM);
    emit({ kind: 'failed', failure: { kind: 'timeout' } });
    await publisher.reconnect(STREAM);
    emit({ kind: 'connected' });
    emit({ kind: 'failed', failure: { kind: 'timeout' } }, 0);
    expect(last()).toEqual({ kind: 'connected' });
  });
});

describe('재연결 취소', () => {
  it('재연결 API 응답 전이면 요청을 취소하고 늦은 응답으로 연결하지 않는다', async () => {
    const pending = deferred<PreparedStream>();
    request.mockReturnValueOnce(pending.promise);
    const { publisher, last } = setup();
    const reconnecting = publisher.reconnect(STREAM);
    publisher.cancelReconnect();
    expect(request.mock.calls[0]?.[0].signal?.aborted).toBe(true);
    pending.resolve(PREPARED);
    await reconnecting;
    expect(start).not.toHaveBeenCalled();
    expect(last()).toEqual({ kind: 'idle' });
  });

  it('WHIP 연결 중이면 연결을 닫아 서버 세션 정리를 맡긴다', async () => {
    const { publisher, last } = setup();
    await publisher.reconnect(STREAM);
    publisher.cancelReconnect();
    expect(close).toHaveBeenCalledTimes(1);
    emit({ kind: 'connected' });
    expect(last()).toEqual({ kind: 'idle' });
  });

  it('재연결로 이미 송출 중이거나 처음 시작한 송출이면 건드리지 않는다', async () => {
    const { publisher, last } = setup();
    await publisher.reconnect(STREAM);
    emit({ kind: 'connected' });
    publisher.cancelReconnect();
    await publisher.start(STREAM);
    expect(last()).toEqual({ kind: 'connected' });
    publisher.stop();
    await publisher.start(STREAM);
    publisher.cancelReconnect();
    expect(close).toHaveBeenCalledTimes(1);
    expect(last()?.kind).toBe('connecting');
  });
});

describe('현재 연결의 송출 코덱(FE-D244)', () => {
  async function sendingVp8() {
    const app = setup();
    await app.publisher.start(STREAM);
    emit({ kind: 'connected' });
    emitCodec('video/VP8');
    expect(app.codec()).toBe('video/VP8');
    return app;
  }

  it('재연결을 시작하면 바로 모름으로 되돌리고 새 연결이 확인할 때까지 유지한다', async () => {
    const { publisher, codec } = await sendingVp8();
    emit({ kind: 'disconnected' });
    expect(codec()).toBe('video/VP8');
    const reconnecting = publisher.reconnect(STREAM);
    expect(codec()).toBeNull();
    await reconnecting;
    emit({ kind: 'connected' });
    expect(codec()).toBeNull();
    emitCodec('video/H264');
    expect(codec()).toBe('video/H264');
  });

  it('재연결 뒤 이전 연결이 늦게 알린 코덱은 버린다', async () => {
    const { publisher, codec } = await sendingVp8();
    emit({ kind: 'disconnected' });
    await publisher.reconnect(STREAM);
    emitCodec('video/VP8', 0);
    expect(codec()).toBeNull();
  });

  it('중단하면 모름으로 되돌리고 늦게 알린 코덱은 버린다', async () => {
    const { publisher, codec } = await sendingVp8();
    publisher.stop();
    expect(codec()).toBeNull();
    emitCodec('video/VP8');
    expect(codec()).toBeNull();
  });

  it('연결이 실패하면 모름으로 되돌린다', async () => {
    const { codec } = await sendingVp8();
    emit({ kind: 'failed', failure: { kind: 'connection-failed' } });
    expect(codec()).toBeNull();
  });
});
