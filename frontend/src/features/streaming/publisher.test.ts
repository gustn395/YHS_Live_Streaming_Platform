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

function setup() {
  const states: PublishState[] = [];
  const publisher = createPublisher({ client, broadcastId: 5, onChange: (s) => states.push(s) });
  return { publisher, states, kinds: () => states.map((s) => s.kind), last: () => states.at(-1) };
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
