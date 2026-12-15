import axios, { type AxiosInstance } from 'axios';
import { ApiError, type ApiFailure } from './apiError';
import { isCsrfInvalid, isUnauthenticated } from './authErrorCodes';
import { createCsrfTokenSource, CSRF_HEADER_NAME, isCsrfTargetAllowed, isUnsafeMethod } from './csrfToken';
import { parseProblemDetail } from './problemDetail';
import { ApiRequestError, DEFAULT_TIMEOUT_MS, resolveTimeoutMs, type ApiRequest } from './requestOptions';
import { combineSignals } from './signals';
import { API_BASE_PATH, toApiPath } from './urlGuard';

/**
 * 인스턴스 보안 기본값. 요청별로 바꿀 수 없다(FE-D013, FE-D014).
 * - Axios의 XSRF 자동 처리는 끈다(withXSRFToken === false면 Axios는 헤더를 붙이지 않는다). CSRF 헤더는 request()가
 *   상태 변경 요청에만 직접 붙인다(FE-D020, FE-D031).
 * - allowAbsoluteUrls: false면 baseURL을 항상 앞에 붙인다. 경로 검증(toApiPath)의 보조 장치다.
 */
export const AXIOS_SECURITY_DEFAULTS = {
  baseURL: API_BASE_PATH,
  allowAbsoluteUrls: false,
  withXSRFToken: false,
  xsrfCookieName: '',
  xsrfHeaderName: '',
  withCredentials: false,
  adapter: 'xhr',
} as const;

/** 2xx 본문을 검사·변환한다. status는 응답 상태 코드다(예: 201만 성공으로 보는 계약 검사, FE-D031). */
export type ResponseParser<T> = (data: unknown, status: number) => T | Promise<T>;

/**
 * shared/api가 인증 상태에 대해 아는 전부다. 구현은 features/auth가 붙인다(순환 의존 방지).
 */
export interface AuthBridge {
  /** 현재 인증 세대(FE-D011). */
  currentEpoch(): number;
  /** 그 세대의 session 요청이 쓸 signal. 세대가 바뀌면 abort된다. */
  sessionSignal(epoch: number): AbortSignal;
  /**
   * session 요청이 401 AUTH_UNAUTHENTICATED를 받았다. 인증 확인 절차(Refresh 포함)를 한 번 요청한다(FE-D047).
   * 같은 인증 주체로 계속 쓸 수 있으면 'usable'. 그 밖(세션 종료·재인증 필요·일시 장애·결과 불명)은 받는 쪽이 상태를 정하고
   * 'unavailable'을 돌려준다. 세대 확인은 받는 쪽과 Client가 모두 한다.
   */
  recoverSession(epoch: number): Promise<'usable' | 'unavailable'>;
  /**
   * 인증 쿠키 공통 잠금 안에서 send를 실행한다(FE-D046·FE-D061). `authCookieLock` 요청만 쓴다. lockSignal은 보유 상한에
   * abort되고, Web Locks가 없는 환경(FE-D046 미지원 예외)은 lockSignal 없이 실행한다. 대기 초과는 timeout, 대기 중 취소는
   * canceled를 모두 beforeSend로 던진다. 잠금 안에서 인증 상태도 다시 확인한다. 없으면 잠금 요청을 보내지 않는다.
   */
  runWithAuthLock?<T>(send: AuthLockedSend<T>, signal: AbortSignal | undefined): Promise<T>;
}

/** 인증 쿠키 잠금 안에서 실행할 전송. lockSignal은 보유 상한 signal이고, Web Locks 미지원이면 undefined다(FE-D061). */
export type AuthLockedSend<T> = (lockSignal: AbortSignal | undefined) => Promise<T>;

export interface ApiClient {
  /** 실패는 ApiError(서버·전송), 요청 전 검증 실패는 ApiRequestError로 reject한다. */
  request<T = unknown>(request: ApiRequest, parse?: ResponseParser<T>): Promise<T>;
  /** 브리지는 하나만 붙는다. 돌려준 함수로 해제한다. */
  attachAuthBridge(bridge: AuthBridge): () => void;
  /**
   * 공통 Client 밖의 연결(채팅 STOMP CONNECT)이 실을 CSRF 토큰(FE-D140). 상태 변경 요청과 같은 소스를 쓴다: 쿠키를 다시 읽고,
   * 없으면 `/csrf`를 single-flight로 부른다. 호출하는 쪽은 값을 저장하지 않고 연결마다 다시 부른다. 실패는 ApiError로 reject한다.
   */
  obtainCsrfToken(signal?: AbortSignal): Promise<string>;
}


const CSRF_TOKEN_PATH = '/v1/auth/csrf';

/** Retry-After를 1 이상의 안전한 정수 초로만 읽는다. 그 밖(누락·0·음수·소수·날짜·범위 초과)은 undefined(FE-D031). */
export function parseRetryAfterSeconds(value: unknown): number | undefined {
  if (typeof value !== 'string' || !/^\d+$/.test(value.trim())) return undefined;
  const seconds = Number(value.trim());
  return Number.isSafeInteger(seconds) && seconds >= 1 ? seconds : undefined;
}

/** 전송 결과. recoverable401은 자동 복구 대상인 session 범위 401이다(FE-D047). */
interface Transmitted {
  status: number;
  data: unknown;
  recoverable401: { failure: ApiFailure; cause: unknown } | null;
}

/** 잠금 보유 상한으로 끊겼는지. 공통 잠금은 상한 초과 때 TimeoutError를 이유로 넣는다(authLock). */
function isHoldTimeout(lockSignal: AbortSignal | undefined): boolean {
  if (lockSignal?.aborted !== true) return false;
  const reason: unknown = lockSignal.reason;
  return reason instanceof DOMException && reason.name === 'TimeoutError';
}

/** promise를 기다리되 signal이 취소되면 'aborted'로 먼저 끝낸다. promise 자체는 취소하지 않는다. */
function untilAborted<T>(promise: Promise<T>, signal: AbortSignal | undefined): Promise<T | 'aborted'> {
  if (signal === undefined) return promise;
  if (signal.aborted) return Promise.resolve('aborted');
  return new Promise<T | 'aborted'>((resolve, reject) => {
    const onAbort = () => resolve('aborted');
    signal.addEventListener('abort', onAbort, { once: true });
    promise.then(
      (value) => {
        signal.removeEventListener('abort', onAbort);
        resolve(value);
      },
      (error: unknown) => {
        signal.removeEventListener('abort', onAbort);
        reject(error instanceof Error ? error : new Error(String(error), { cause: error }));
      },
    );
  });
}

function toFailure(error: unknown): ApiFailure {
  if (axios.isCancel(error)) return { kind: 'canceled' };
  if (!axios.isAxiosError(error)) return { kind: 'network' };
  if (error.code === 'ETIMEDOUT') return { kind: 'timeout' };
  const response = error.response;
  if (!response) return { kind: 'network' };
  const contentType = response.headers['content-type'];
  const retryAfterSeconds = parseRetryAfterSeconds(response.headers['retry-after']);
  return {
    kind: 'http',
    status: response.status,
    problem: parseProblemDetail(typeof contentType === 'string' ? contentType : undefined, response.data),
    ...(retryAfterSeconds === undefined ? {} : { retryAfterSeconds }),
  };
}

export function createApiClient(): ApiClient {
  // 원본 인스턴스는 이 함수 밖으로 내보내지 않는다(FE-D013).
  const instance: AxiosInstance = axios.create({
    ...AXIOS_SECURITY_DEFAULTS,
    transitional: { clarifyTimeoutError: true },
  });

  let bridge: AuthBridge | null = null;

  // 발급 API는 인증과 무관한 공개 GET이다(authScope none). 개별 요청의 취소와 묶지 않는다(FE-D031).
  const csrf = createCsrfTokenSource(async () => {
    try {
      await instance.request({ method: 'get', url: CSRF_TOKEN_PATH, timeout: DEFAULT_TIMEOUT_MS });
    } catch (error) {
      throw new ApiError(toFailure(error), { cause: error });
    }
  });

  /** 상태 변경 요청이면 CSRF 헤더를 만든다. 최종 URL이 같은 출처 /api/ 밖이면 요청하지 않는다. */
  async function csrfHeaders(request: ApiRequest, path: string, signal: AbortSignal | undefined) {
    if (!isUnsafeMethod(request.method)) return undefined;
    if (!isCsrfTargetAllowed(instance.getUri({ url: path }), window.location.origin)) {
      throw new ApiRequestError(`CSRF 토큰을 붙일 수 없는 요청 URL: ${JSON.stringify(path)}`);
    }
    return { [CSRF_HEADER_NAME]: await csrf.obtain(signal) };
  }

  return {
    attachAuthBridge(next: AuthBridge): () => void {
      if (bridge !== null) throw new Error('AuthBridge가 이미 연결되어 있다');
      bridge = next;
      return () => {
        if (bridge === next) bridge = null;
      };
    },

    request<T>(request: ApiRequest, parse?: ResponseParser<T>): Promise<T> {
      return send(request, parse, false);
    },

    obtainCsrfToken(signal?: AbortSignal): Promise<string> {
      return csrf.obtain(signal);
    },
  };

  /** retried는 자동 재요청인지다. 자동 재요청은 다시 복구하지 않는다(최대 1회, FE-D047). */
  async function send<T>(request: ApiRequest, parse: ResponseParser<T> | undefined, retried: boolean): Promise<T> {
    const path = toApiPath(request.path);
    const timeout = resolveTimeoutMs(request.timeoutMs);

    if (request.authCookieLock && request.authScope !== 'session') {
      throw new ApiRequestError('authCookieLock은 session 범위 요청에서만 쓴다');
    }
    // session 요청은 시작 세대를 기억하고 그 세대의 signal을 함께 쓴다(FE-D011).
    let session: { bridge: AuthBridge; epoch: number } | null = null;
    if (request.authScope === 'session') {
      if (bridge === null) throw new ApiRequestError('session 요청에는 AuthBridge 연결이 필요하다');
      session = { bridge, epoch: bridge.currentEpoch() };
    }
    // 잠금 메서드가 없는 브리지로 잠금 요청을 잠금 없이 보내지 않는다(FE-D061). Web Locks 미지원은 브리지가 처리한다.
    const runWithAuthLock = request.authCookieLock ? session?.bridge.runWithAuthLock?.bind(session.bridge) : undefined;
    if (request.authCookieLock && runWithAuthLock === undefined) {
      throw new ApiRequestError('authCookieLock 요청에는 AuthBridge.runWithAuthLock이 필요하다');
    }
    const isStale = () => session !== null && session.bridge.currentEpoch() !== session.epoch;

    /**
     * CSRF 읽기부터 응답 수신까지. 잠금 요청이면 이 함수 전체가 잠금 안에서 돈다. lockSignal은 보유 상한이다:
     * 전송 전에 끊기면 timeout·beforeSend, 전송 시작 뒤에 끊기면 timeout(결과 불명). 세대 변경·호출자 취소는 canceled다.
     */
    const transmit = async (lockSignal: AbortSignal | undefined): Promise<Transmitted> => {
      // 보유 상한은 잠금이 넣은 이유(TimeoutError)로만 판정한다. 대기 signal 취소가 전파된 abort는 취소다(세대 증가 전에 abort가 먼저 온다).
      const holdExpired = () => isHoldTimeout(lockSignal) && !isStale() && request.signal?.aborted !== true;
      // 잠금을 기다리는 동안 세대가 바뀌었거나 취소됐으면 보내지 않는다(전송 직전 검사, FE-D061).
      if (request.authCookieLock && (isStale() || request.signal?.aborted === true)) {
        throw new ApiError({ kind: 'canceled' }, { beforeSend: true });
      }
      const combined = combineSignals([request.signal, session?.bridge.sessionSignal(session.epoch), lockSignal]);
      let headers: Record<string, string> | undefined;
      try {
        headers = await csrfHeaders(request, path, combined.signal);
      } catch (error) {
        combined.release();
        if (error instanceof ApiRequestError) throw error;
        // 토큰을 기다리는 동안 세대가 바뀌었으면 보내지 않고 취소로 끝낸다(FE-D011). 모두 전송 전 실패다(beforeSend).
        if (isStale()) throw new ApiError({ kind: 'canceled' }, { cause: error, beforeSend: true });
        if (holdExpired()) throw new ApiError({ kind: 'timeout' }, { cause: error, beforeSend: true });
        if (error instanceof ApiError) throw new ApiError(error.failure, { cause: error, beforeSend: true });
        throw error;
      }
      if (isStale()) {
        combined.release();
        throw new ApiError({ kind: 'canceled' }, { beforeSend: true });
      }
      if (holdExpired()) {
        combined.release();
        throw new ApiError({ kind: 'timeout' }, { beforeSend: true });
      }
      try {
        const response = await instance.request({
          method: request.method,
          url: path,
          timeout,
          data: request.data,
          ...(headers === undefined ? {} : { headers }),
          ...(request.params === undefined ? {} : { params: request.params }),
          ...(combined.signal === undefined ? {} : { signal: combined.signal }),
        });
        return { status: response.status, data: response.data, recoverable401: null };
      } catch (error) {
        const failure = toFailure(error);
        // 원래 요청은 다시 보내지 않는다. 다음 상태 변경 요청 전에만 토큰을 다시 거친다(FE-D021, FE-D031).
        // CSRF 토큰은 인증 세대와 따로 산다. 세대가 바뀐 응답이어도 보낸 토큰이 아직 쿠키에 있으면 복구 정보를 남기고,
        // 쿠키가 이미 바뀌었으면 markInvalid가 무시한다. 응답 자체는 아래에서 canceled로 버린다.
        if (isCsrfInvalid(failure)) csrf.markInvalid(headers?.[CSRF_HEADER_NAME] ?? null);
        if (isStale()) throw new ApiError({ kind: 'canceled' }, { cause: error });
        // 잠금 보유 상한으로 끊긴 전송은 서버 반영 여부를 모른다(FE-D058 (4)의 결과 불명).
        if (holdExpired()) throw new ApiError({ kind: 'timeout' }, { cause: error });
        // session 범위의 401만 자동 복구 대상이다. none·initialization(공개 인증 요청, 인증 확인용 /me)은 그대로 실패한다.
        if (session === null || !isUnauthenticated(failure) || retried) throw new ApiError(failure, { cause: error });
        return { status: 0, data: undefined, recoverable401: { failure, cause: error } };
      } finally {
        combined.release();
      }
    };

    let transmitted: Transmitted;
    if (runWithAuthLock !== undefined && session !== null) {
      // 잠금 대기는 호출자 취소·세대 변경으로 끊는다. 401 복구는 잠금을 놓은 뒤 아래에서 한다(교착 방지, FE-D061).
      const lockWait = combineSignals([request.signal, session.bridge.sessionSignal(session.epoch)]);
      try {
        transmitted = await runWithAuthLock(transmit, lockWait.signal);
      } finally {
        lockWait.release();
      }
    } else {
      transmitted = await transmit(undefined);
    }
    const { status, data, recoverable401: unauthenticated } = transmitted;
    if (unauthenticated !== null && session !== null) {
      // Interceptor는 이동하지 않는다. 상태 갱신은 받는 쪽이 하고 이동은 가드가 맡는다(FE-D010).
      // 복구 절차는 공유하되, 이 요청의 기다림만 호출자 signal이나 세대 변경으로 끊을 수 있다(복구 자체는 계속된다).
      const recoveryWait = combineSignals([request.signal, session.bridge.sessionSignal(session.epoch)]);
      let outcome: Awaited<ReturnType<AuthBridge['recoverSession']>> | 'aborted';
      try {
        outcome = await untilAborted(session.bridge.recoverSession(session.epoch), recoveryWait.signal);
      } finally {
        recoveryWait.release();
      }
      if (outcome === 'aborted' || isStale()) throw new ApiError({ kind: 'canceled' }, { cause: unauthenticated.cause });
      if (outcome === 'usable') {
        if (request.method === 'get') return send(request, parse, true);
        // 상태 변경 요청은 인증을 갱신했어도 다시 보내지 않는다(FE-D047). 다시 시도 안내용 실패다.
        throw new ApiError({ kind: 'session-renewed' }, { cause: unauthenticated.cause });
      }
      throw new ApiError(unauthenticated.failure, { cause: unauthenticated.cause });
    }
    if (isStale()) throw new ApiError({ kind: 'canceled' });
    if (!parse) return data as T;
    let parsed: T;
    try {
      // 비동기 parse도 기다려 형식 오류를 invalid-response로 바꾼다.
      parsed = await parse(data, status);
    } catch (error) {
      // 이미 버릴 오래된 세대의 응답이면 형식 오류가 아니라 취소다(FE-D011).
      if (isStale()) throw new ApiError({ kind: 'canceled' }, { cause: error });
      throw new ApiError({ kind: 'invalid-response', status }, { cause: error });
    }
    // 파싱하는 동안 세대가 바뀌었으면 결과를 버린다.
    if (isStale()) throw new ApiError({ kind: 'canceled' });
    return parsed;
  }
}
