export interface FieldError {
  field: string;
  message: string;
}

/** ProblemDetail(G-D003)에서 꺼낸 값. Backend가 보내지 않은 값은 만들지 않는다. */
export interface ProblemInfo {
  code?: string;
  title?: string;
  detail?: string;
  fieldErrors: FieldError[];
}

export type ApiFailure =
  /**
   * 서버가 오류 status로 응답했다. ProblemDetail이 아니면 problem은 null이다.
   * retryAfterSeconds는 Retry-After가 1 이상의 안전한 정수 초일 때만 있다(FE-D031).
   */
  | { kind: 'http'; status: number; problem: ProblemInfo | null; retryAfterSeconds?: number }
  /** 2xx인데 본문 형식이 기대와 다르다. */
  | { kind: 'invalid-response'; status: number }
  | { kind: 'network' }
  | { kind: 'timeout' }
  /** CSRF 발급 API는 성공했는데 쿠키를 읽을 수 없다(예: 쿠키 차단). 원래 요청은 보내지 않았다(FE-D031). */
  | { kind: 'csrf-unavailable' }
  /** 호출자·인증 전환·Deadline으로 취소했거나, 오래된 인증 세대의 응답이라 버렸다. 화면 오류로 표시하지 않는다. */
  | { kind: 'canceled' }
  /**
   * 상태 변경 요청이 401을 받아 인증을 갱신했지만 원래 요청은 다시 보내지 않았다(FE-D047). 다시 시도하도록 안내한다.
   * 요청을 막는 장치가 아니다(인증 확인 중 일괄 차단은 하지 않는다, FE-D050).
   */
  | { kind: 'session-renewed' };

export class ApiError extends Error {
  override readonly name = 'ApiError';
  readonly failure: ApiFailure;
  /**
   * 요청을 서버로 보내기 전에 끝났는지(CSRF 토큰 확보 실패·전송 전 취소 등). 서버 상태가 바뀌지 않았음이 확정된 실패다.
   * Refresh 결과 불명 판정에서 전송 전 실패를 구분하는 데 쓴다(FE-D048 (4)).
   */
  readonly beforeSend: boolean;

  constructor(failure: ApiFailure, options?: { cause?: unknown; beforeSend?: boolean }) {
    super(`API 요청 실패: ${failure.kind}`, options?.cause === undefined ? undefined : { cause: options.cause });
    this.failure = failure;
    this.beforeSend = options?.beforeSend ?? false;
  }
}

export function isApiError(error: unknown): error is ApiError {
  return error instanceof ApiError;
}
