import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { deleteMediaSession, isMediaError, postOffer } from './mediaFetch';

// FE-T099 (3)·(4): 쿠키 제외·리다이렉트 차단·자격증명 비노출과 실패 구분(FE-D111).
const MEDIA = `${window.location.origin}/live/0123456789abcdef0123456789abcdef/whip`;
const SESSION = `${MEDIA}/3f2b8c1e-7a4d-4e5f-9b6a-1c2d3e4f5a6b`;
const CREDENTIAL = 'secret-credential';
const SDP = { 'Content-Type': 'application/sdp' };

const fetchMock = vi.fn<typeof fetch>();
const created = (headers: Record<string, string> = {}, body: BodyInit | null = 'answer') =>
  new Response(body, { status: 201, headers: { ...SDP, Location: SESSION, ...headers } });
/** signal이 취소될 때까지 끝나지 않는 요청. */
const hang: typeof fetch = (_, init) =>
  new Promise((_resolve, reject) => {
    init?.signal?.addEventListener('abort', () => reject(new DOMException('aborted', 'AbortError')));
  });

async function failureOf(promise: Promise<unknown>) {
  const error: unknown = await promise.then(
    () => null,
    (e: unknown) => e,
  );
  if (!isMediaError(error)) throw new Error('MediaError가 아니다');
  return error.failure;
}

beforeEach(() => {
  fetchMock.mockReset();
  vi.stubGlobal('fetch', fetchMock);
});
afterEach(() => {
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

describe('postOffer', () => {
  it('쿠키 없이, 리다이렉트를 막고 offer를 보내 answer와 세션 URL을 받는다', async () => {
    fetchMock.mockResolvedValue(created());
    const onSession = vi.fn();
    await expect(postOffer(MEDIA, 'offer', CREDENTIAL, onSession)).resolves.toBe('answer');
    expect(onSession).toHaveBeenCalledExactlyOnceWith(SESSION);
    const [url, init] = fetchMock.mock.calls[0] ?? [];
    expect(url).toBe(MEDIA);
    expect(init).toMatchObject({ method: 'POST', credentials: 'omit', redirect: 'error', body: 'offer' });
    expect(Object.fromEntries(new Headers(init?.headers))).toEqual({
      'content-type': 'application/sdp',
      authorization: `Bearer ${CREDENTIAL}`,
    });
  });

  it('자격증명이 없으면(시청) Authorization을 보내지 않는다', async () => {
    fetchMock.mockResolvedValue(created());
    await postOffer(MEDIA, 'offer', null, vi.fn());
    expect(new Headers(fetchMock.mock.calls[0]?.[1]?.headers).has('authorization')).toBe(false);
  });

  it.each([401, 404, 500])('HTTP %i는 상태와 함께 거부로 구분한다', async (status) => {
    fetchMock.mockResolvedValue(new Response('x', { status }));
    expect(await failureOf(postOffer(MEDIA, 'offer', null, vi.fn()))).toEqual({ kind: 'rejected', status });
  });

  it('연결 오류와 차단된 리다이렉트는 network다', async () => {
    fetchMock.mockRejectedValue(new TypeError('Failed to fetch'));
    expect(await failureOf(postOffer(MEDIA, 'offer', null, vi.fn()))).toEqual({ kind: 'network' });
  });

  it.each([
    ['201이 아닌 2xx', () => new Response('answer', { status: 200, headers: { ...SDP, Location: SESSION } })],
    ['SDP가 아닌 본문', () => created({ 'Content-Type': 'text/html' })],
    ['허용하지 않은 Location', () => created({ Location: 'https://evil.example/x' })],
    ['빈 answer', () => created({}, '')],
  ])('%s은 형식 오류다', async (_, response) => {
    fetchMock.mockResolvedValue(response());
    expect(await failureOf(postOffer(MEDIA, 'offer', null, vi.fn()))).toEqual({ kind: 'invalid-response' });
  });

  it('허용하지 않은 Location은 세션 URL로 알리지 않는다', async () => {
    fetchMock.mockResolvedValue(created({ Location: 'https://evil.example/x' }));
    const onSession = vi.fn();
    await failureOf(postOffer(MEDIA, 'offer', null, onSession));
    expect(onSession).not.toHaveBeenCalled();
  });

  it('본문을 읽다 실패해도 먼저 받은 세션 URL은 알린다', async () => {
    const broken = new ReadableStream({ start: (c) => c.error(new TypeError('끊김')) });
    fetchMock.mockResolvedValue(created({}, broken));
    const onSession = vi.fn();
    expect(await failureOf(postOffer(MEDIA, 'offer', null, onSession))).toEqual({ kind: 'network' });
    expect(onSession).toHaveBeenCalledWith(SESSION);
  });

  it('10초 안에 응답이 없으면 시간 초과다', async () => {
    vi.useFakeTimers();
    fetchMock.mockImplementation(hang);
    const failure = failureOf(postOffer(MEDIA, 'offer', null, vi.fn()));
    await vi.advanceTimersByTimeAsync(9_999);
    expect(fetchMock.mock.calls[0]?.[1]?.signal?.aborted).toBe(false);
    await vi.advanceTimersByTimeAsync(1);
    expect(await failure).toEqual({ kind: 'timeout' });
  });

  it('실패해도 자격증명이 오류와 콘솔에 남지 않는다', async () => {
    const logs = (['log', 'info', 'warn', 'error', 'debug'] as const).map((m) => vi.spyOn(console, m));
    fetchMock.mockRejectedValue(new TypeError('Failed to fetch'));
    const error = await postOffer(MEDIA, 'offer', CREDENTIAL, vi.fn()).catch((e: unknown) => e as Error);
    expect(error).toBeInstanceOf(Error);
    expect(`${String(error)}${JSON.stringify(error)}${String((error as Error).stack)}`).not.toContain(CREDENTIAL);
    logs.forEach((log) => expect(log).not.toHaveBeenCalled());
  });
});

describe('deleteMediaSession', () => {
  it('쿠키 없이, 화면을 떠나도 보내지도록 DELETE한다', async () => {
    fetchMock.mockResolvedValue(new Response(null, { status: 200 }));
    await expect(deleteMediaSession(SESSION)).resolves.toBe(true);
    expect(fetchMock.mock.calls[0]?.[0]).toBe(SESSION);
    expect(fetchMock.mock.calls[0]?.[1]).toMatchObject({ method: 'DELETE', credentials: 'omit', redirect: 'error', keepalive: true });
  });

  it('이미 없는 세션(404)은 정리된 것이다', async () => {
    fetchMock.mockResolvedValue(new Response(null, { status: 404 }));
    await expect(deleteMediaSession(SESSION)).resolves.toBe(true);
  });

  it.each([
    ['HTTP 오류', () => Promise.resolve(new Response(null, { status: 502 }))],
    ['네트워크 오류', () => Promise.reject(new TypeError('x'))],
  ])('%s면 던지지 않고 실패를 알린다', async (_, respond) => {
    fetchMock.mockImplementation(respond);
    await expect(deleteMediaSession(SESSION)).resolves.toBe(false);
  });

  it('10초 안에 응답이 없으면 실패다', async () => {
    vi.useFakeTimers();
    fetchMock.mockImplementation(hang);
    const result = deleteMediaSession(SESSION);
    await vi.advanceTimersByTimeAsync(10_000);
    await expect(result).resolves.toBe(false);
  });
});
