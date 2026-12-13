import { http, HttpResponse } from 'msw';
import { describe, expect, it } from 'vitest';
import { createApiClient, type AuthBridge } from '../../shared/api/apiClient';
import { ApiError, isApiError } from '../../shared/api/apiError';
import { server } from '../../test/msw/server';
import { fetchStreamPlayback, fetchStreamStatus, fetchViewerCount, prepareStream, reconnectStream, stopBroadcast, streamErrorCode } from './streamingApi';

// FE-T099 (1): 송출 준비(ST-D020·ST-D023)·재생 정보(ST-D031)·송출 상태(ST-D032) 계약.
const PREPARED = {
  broadcastId: 10,
  streamSessionId: '3f2b8c1e-7a4d-4e5f-9b6a-1c2d3e4f5a6b',
  publishUrl: 'http://localhost:3000/live/0123456789abcdef0123456789abcdef/whip',
  publishCredential: 'k3J8vQ2mX9pL4sT7wY1zB6nC0dF5gH8jR2uV9xA3eE',
  credentialExpiresAt: '2026-12-10T12:05:00Z',
};
const PLAYBACK_URL = 'http://localhost:3000/live/0123456789abcdef0123456789abcdef/whep';
const START = '*/api/v1/broadcasts/10/start';

const bridge: AuthBridge = {
  currentEpoch: () => 1,
  sessionSignal: () => new AbortController().signal,
  recoverSession: () => Promise.resolve('unavailable'),
};

function sessionClient() {
  document.cookie = 'XSRF-TOKEN=csrf; path=/';
  const client = createApiClient();
  client.attachAuthBridge(bridge);
  return client;
}

async function failureOf(promise: Promise<unknown>) {
  const error: unknown = await promise.then(
    () => null,
    (e: unknown) => e,
  );
  if (!isApiError(error)) throw new Error('ApiError가 아니다');
  return error;
}

describe('prepareStream', () => {
  it('송출 준비를 요청하고 응답을 그대로 돌려준다', async () => {
    let csrf: string | null = null;
    server.use(
      http.post(START, ({ request }) => {
        csrf = request.headers.get('X-XSRF-TOKEN');
        return HttpResponse.json(PREPARED, { status: 201 });
      }),
    );
    await expect(prepareStream(sessionClient(), 10)).resolves.toEqual(PREPARED);
    expect(csrf).toBe('csrf');
  });

  it('인증이 필요한 요청이라 인증 연결이 없으면 보내지 않는다', async () => {
    await expect(prepareStream(createApiClient(), 10)).rejects.toThrow('session 요청');
  });

  it.each([
    ['201이 아님', 200, {}],
    ['다른 방송', 201, { broadcastId: 11 }],
    ['세션 ID 형식', 201, { streamSessionId: 'abc' }],
    ['송출 주소 없음', 201, { publishUrl: null }],
    ['자격증명에 줄바꿈', 201, { publishCredential: 'a\r\nX: 1' }],
    ['빈 자격증명', 201, { publishCredential: '' }],
    ['만료 시각 형식', 201, { credentialExpiresAt: '2026-12-10' }],
  ])('%s이면 형식 오류다', async (_, status, over) => {
    server.use(http.post(START, () => HttpResponse.json({ ...PREPARED, ...over }, { status })));
    const error = await failureOf(prepareStream(sessionClient(), 10));
    expect(error.failure).toEqual({ kind: 'invalid-response', status });
  });

  it.each([
    [409, 'STREAM_NOT_STARTABLE'],
    [409, 'STREAM_SESSION_IN_USE'],
    [409, 'STREAM_SESSION_CONFLICT'],
    [404, 'BROADCAST_NOT_FOUND'],
    [503, 'MEDIA_SERVER_UNAVAILABLE'],
  ])('%i %s를 구분한다', async (status, code) => {
    server.use(
      http.post(START, () => HttpResponse.json({ status, code }, { status, headers: { 'Content-Type': 'application/problem+json' } })),
    );
    expect(streamErrorCode(await failureOf(prepareStream(sessionClient(), 10)))).toBe(code);
  });
});

describe('streamErrorCode', () => {
  it.each([
    ['모르는 code', new ApiError({ kind: 'http', status: 409, problem: { code: 'OTHER', fieldErrors: [] } })],
    ['상태가 다른 code', new ApiError({ kind: 'http', status: 500, problem: { code: 'STREAM_NOT_STARTABLE', fieldErrors: [] } })],
    ['network', new ApiError({ kind: 'network' })],
    ['ApiError가 아님', new Error('x')],
  ])('%s는 null이다', (_, error) => {
    expect(streamErrorCode(error)).toBeNull();
  });
});

describe('fetchStreamPlayback', () => {
  const playback = (body: unknown) => {
    server.use(http.get('*/api/v1/broadcasts/10/stream', () => HttpResponse.json(body as object)));
    return fetchStreamPlayback(createApiClient(), 10);
  };

  it.each([
    ['READY', null],
    ['LIVE', PLAYBACK_URL],
    ['INTERRUPTED', PLAYBACK_URL],
    ['ENDED', null],
  ])('%s 응답을 인증 없이 받는다', async (status, playbackUrl) => {
    const body = { broadcastId: 10, status, playbackUrl };
    await expect(playback(body)).resolves.toEqual(body);
  });

  it.each([
    ['다른 방송', { broadcastId: 11, status: 'LIVE', playbackUrl: PLAYBACK_URL }],
    ['모르는 상태', { broadcastId: 10, status: 'DELETED', playbackUrl: null }],
    ['LIVE인데 주소 없음', { broadcastId: 10, status: 'LIVE', playbackUrl: null }],
    ['ENDED인데 주소 있음', { broadcastId: 10, status: 'ENDED', playbackUrl: PLAYBACK_URL }],
  ])('%s이면 형식 오류다', async (_, body) => {
    expect((await failureOf(playback(body))).failure).toEqual({ kind: 'invalid-response', status: 200 });
  });
});

describe('fetchStreamStatus', () => {
  const status = (body: unknown) => {
    server.use(http.get('*/api/v1/broadcasts/10/stream/status', () => HttpResponse.json(body as object)));
    return fetchStreamStatus(createApiClient(), 10);
  };

  it('방송 상태와 송출 확인이 어긋나도 정상 응답이다(ST-D032)', async () => {
    const body = { broadcastId: 10, status: 'LIVE', publishConfirmed: false };
    await expect(status(body)).resolves.toEqual(body);
  });

  it('publishConfirmed가 boolean이 아니면 형식 오류다', async () => {
    const error = await failureOf(status({ broadcastId: 10, status: 'LIVE', publishConfirmed: 'true' }));
    expect(error.failure).toEqual({ kind: 'invalid-response', status: 200 });
  });
});

// FE-T102 (3): 시청자 수(ST-D047). null은 집계 불가, 0은 정상 집계다(FE-D135 (4)).
describe('fetchViewerCount', () => {
  const viewers = (body: unknown, status = 200) => {
    server.use(http.get('*/api/v1/broadcasts/10/viewers', () => HttpResponse.json(body as object, { status })));
    return fetchViewerCount(createApiClient(), 10);
  };

  it.each([[7], [0], [null]])('viewerCount %s를 인증 없이 받는다', async (viewerCount) => {
    await expect(viewers({ broadcastId: 10, viewerCount })).resolves.toEqual({ broadcastId: 10, viewerCount });
  });

  it.each([
    ['다른 방송', { broadcastId: 11, viewerCount: 1 }],
    ['음수', { broadcastId: 10, viewerCount: -1 }],
    ['소수', { broadcastId: 10, viewerCount: 1.5 }],
    ['문자열', { broadcastId: 10, viewerCount: '3' }],
    ['누락', { broadcastId: 10 }],
  ])('%s이면 형식 오류다', async (_, body) => {
    expect((await failureOf(viewers(body))).failure).toEqual({ kind: 'invalid-response', status: 200 });
  });
});

// FE-T100 (2): 재연결(ST-D035). 성공 응답은 송출 준비와 같다.
describe('reconnectStream', () => {
  const RECONNECT = '*/api/v1/broadcasts/10/reconnect';

  it('재연결을 CSRF와 함께 요청하고 새 자격증명을 돌려준다', async () => {
    let csrf: string | null = null;
    server.use(
      http.post(RECONNECT, ({ request }) => {
        csrf = request.headers.get('X-XSRF-TOKEN');
        return HttpResponse.json(PREPARED, { status: 201 });
      }),
    );
    await expect(reconnectStream(sessionClient(), 10)).resolves.toEqual(PREPARED);
    expect(csrf).toBe('csrf');
  });

  it('인증이 필요한 요청이라 인증 연결이 없으면 보내지 않는다', async () => {
    await expect(reconnectStream(createApiClient(), 10)).rejects.toThrow('session 요청');
  });

  it('응답 형식이 어긋나면 형식 오류다', async () => {
    server.use(http.post(RECONNECT, () => HttpResponse.json({ ...PREPARED, publishCredential: '' }, { status: 201 })));
    expect((await failureOf(reconnectStream(sessionClient(), 10))).failure).toEqual({ kind: 'invalid-response', status: 201 });
  });

  it.each([
    [409, 'STREAM_NOT_RECONNECTABLE'],
    [409, 'STREAM_RECONNECT_EXPIRED'],
    [409, 'STREAM_SESSION_IN_USE'],
    [503, 'MEDIA_SERVER_UNAVAILABLE'],
  ])('%i %s를 구분한다', async (status, code) => {
    server.use(
      http.post(RECONNECT, () => HttpResponse.json({ status, code }, { status, headers: { 'Content-Type': 'application/problem+json' } })),
    );
    expect(streamErrorCode(await failureOf(reconnectStream(sessionClient(), 10)))).toBe(code);
  });
});

// FE-T101: 방송 종료(ST-D036).
describe('stopBroadcast', () => {
  const STOP = '*/api/v1/broadcasts/10/stop';

  it.each([true, false])('종료를 CSRF와 함께 요청하고 mediaStopped=%s를 돌려준다', async (mediaStopped) => {
    let csrf: string | null = null;
    server.use(
      http.post(STOP, ({ request }) => {
        csrf = request.headers.get('X-XSRF-TOKEN');
        return HttpResponse.json({ broadcastId: 10, status: 'ENDED', mediaStopped });
      }),
    );
    await expect(stopBroadcast(sessionClient(), 10)).resolves.toEqual({ broadcastId: 10, status: 'ENDED', mediaStopped });
    expect(csrf).toBe('csrf');
  });

  it('인증이 필요한 요청이라 인증 연결이 없으면 보내지 않는다', async () => {
    await expect(stopBroadcast(createApiClient(), 10)).rejects.toThrow('session 요청');
  });

  it.each([
    ['ENDED가 아님', { broadcastId: 10, status: 'LIVE', mediaStopped: true }],
    ['다른 방송', { broadcastId: 11, status: 'ENDED', mediaStopped: true }],
    ['mediaStopped 형식', { broadcastId: 10, status: 'ENDED', mediaStopped: 'true' }],
  ])('%s이면 형식 오류다', async (_, body) => {
    server.use(http.post(STOP, () => HttpResponse.json(body)));
    expect((await failureOf(stopBroadcast(sessionClient(), 10))).failure).toEqual({ kind: 'invalid-response', status: 200 });
  });

  it.each([
    [409, 'STREAM_NOT_STOPPABLE'],
    [409, 'STREAM_SESSION_CONFLICT'],
    [404, 'BROADCAST_NOT_FOUND'],
  ])('%i %s를 구분한다', async (status, code) => {
    server.use(
      http.post(STOP, () => HttpResponse.json({ status, code }, { status, headers: { 'Content-Type': 'application/problem+json' } })),
    );
    expect(streamErrorCode(await failureOf(stopBroadcast(sessionClient(), 10)))).toBe(code);
  });
});
