import { toSessionUrl } from './mediaUrl';

/** 미디어 연결 실패. 화면은 kind로 안내를 고른다. */
export type MediaFailure =
  /** 허용하지 않는 미디어 주소라 요청하지 않았다(FE-D110). */
  | { kind: 'invalid-url' }
  /** 서버가 거부했다(예: 401 인증 거부, 404 송출 없음). */
  | { kind: 'rejected'; status: number }
  | { kind: 'timeout' }
  /** 연결 오류 또는 차단한 리다이렉트. */
  | { kind: 'network' }
  | { kind: 'invalid-response' }
  /** WebRTC 연결을 만들지 못했거나 끊겼다. */
  | { kind: 'connection-failed' };

export class MediaError extends Error {
  override readonly name = 'MediaError';
  readonly failure: MediaFailure;

  constructor(failure: MediaFailure) {
    super(`미디어 요청 실패: ${failure.kind}`);
    this.failure = failure;
  }
}

export function isMediaError(error: unknown): error is MediaError {
  return error instanceof MediaError;
}

export const MEDIA_REQUEST_TIMEOUT_MS = 10_000;

/** 모든 미디어 요청의 보안 기본값(FE-D111): 로그인 쿠키를 보내지 않고 리다이렉트를 따라가지 않는다. */
const SECURE: RequestInit = { credentials: 'omit', redirect: 'error', cache: 'no-store', referrerPolicy: 'no-referrer' };

/** 응답 처리까지 시간 제한 안에서 실행한다. 자격증명이 섞이지 않도록 원본 오류는 cause로 남기지 않는다. */
async function withTimeout<T>(run: (signal: AbortSignal) => Promise<T>): Promise<T> {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), MEDIA_REQUEST_TIMEOUT_MS);
  try {
    return await run(controller.signal);
  } catch (error) {
    if (isMediaError(error)) throw error;
    throw new MediaError({ kind: controller.signal.aborted ? 'timeout' : 'network' });
  } finally {
    clearTimeout(timer);
  }
}

/**
 * WHIP·WHEP offer를 보내고 answer를 돌려준다. mediaUrl은 호출 전에 isMediaUrl로 검증한다.
 * onSession은 세션 URL을 확보하는 즉시 부른다. 그 뒤 실패해도 호출자가 서버 세션을 정리할 수 있다(FE-D112 (4)).
 */
export function postOffer(
  mediaUrl: string,
  offer: string,
  credential: string | null,
  onSession: (sessionUrl: string) => void,
): Promise<string> {
  return withTimeout(async (signal) => {
    const response = await fetch(mediaUrl, {
      ...SECURE,
      method: 'POST',
      headers: { 'Content-Type': 'application/sdp', ...(credential === null ? {} : { Authorization: `Bearer ${credential}` }) },
      body: offer,
      signal,
    });
    if (!response.ok) throw new MediaError({ kind: 'rejected', status: response.status });
    const sessionUrl = toSessionUrl(response.headers.get('Location'), mediaUrl);
    if (sessionUrl !== null) onSession(sessionUrl);
    const isSdp = response.headers.get('Content-Type')?.startsWith('application/sdp') ?? false;
    if (response.status !== 201 || sessionUrl === null || !isSdp) throw new MediaError({ kind: 'invalid-response' });
    const answer = await response.text();
    if (answer === '') throw new MediaError({ kind: 'invalid-response' });
    return answer;
  });
}

/** 서버 세션을 끝낸다. 성공하거나 이미 없으면(404) true, 그 밖에는 던지지 않고 false다. 다시 보내지 않는다. */
export async function deleteMediaSession(sessionUrl: string): Promise<boolean> {
  try {
    const { ok, status } = await withTimeout((signal) => fetch(sessionUrl, { ...SECURE, method: 'DELETE', keepalive: true, signal }));
    return ok || status === 404;
  } catch {
    return false;
  }
}
