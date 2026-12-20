import { AUTH_SESSION_STORE_UNAVAILABLE, COMMON_RATE_LIMIT_UNAVAILABLE, MEMBER_ACCOUNT_DISABLED } from '../../shared/api/authErrorCodes';
import { isApiError } from '../../shared/api/apiError';
import { classifyFormFailure } from '../../shared/api/formFailure';
import { ApiRequestError } from '../../shared/api/requestOptions';

/** 비밀번호 API 구분. 같은 HTTP 오류라도 API마다 의미가 다르다. */
export type PasswordApi = 'resetRequest' | 'resetConfirm' | 'change';

/**
 * 비밀번호 API 실패의 의미(FE-D064·FE-D066·FE-D068). `unknown`만 서버 반영 여부를 모르는 결과 불명이고, 나머지는
 * 반영되지 않은 것이 확정된 실패다(`silent`은 표시하지 않음). 토큰·입력값을 어떻게 할지는 화면이 정한다.
 * Refresh 결과 불명(FE-D048 (4))과는 별개다.
 */
export type PasswordOutcome =
  | { type: 'silent' }
  | { type: 'unknown' }
  | { type: 'notSent' }
  | { type: 'csrfRetry' }
  | { type: 'csrfUnavailable' }
  | { type: 'tooMany'; retryAfterSeconds?: number; code?: string }
  | { type: 'retryLater' }
  | { type: 'sessionRenewed' }
  | { type: 'accountDisabled' }
  | { type: 'tokenInvalid' }
  | { type: 'breached' }
  | { type: 'currentMismatch' }
  | { type: 'changeNotAllowed' }
  | { type: 'conflict' }
  | { type: 'fieldError'; field: 'email' | 'newPassword'; message: string }
  | { type: 'rejected' };

/** API별로 "반영 안 됨"으로 확정할 수 있는 503 코드. 그 밖의 503은 결과 불명이다. */
const RETRYABLE_503: Record<PasswordApi, readonly string[]> = {
  resetRequest: [COMMON_RATE_LIMIT_UNAVAILABLE],
  resetConfirm: [AUTH_SESSION_STORE_UNAVAILABLE, COMMON_RATE_LIMIT_UNAVAILABLE, 'MEMBER_PASSWORD_CHECK_UNAVAILABLE'],
  change: [AUTH_SESSION_STORE_UNAVAILABLE, 'MEMBER_PASSWORD_CHECK_UNAVAILABLE'],
};

/** API별 필드 오류 대상. */
const FIELD: Record<PasswordApi, 'email' | 'newPassword'> = {
  resetRequest: 'email',
  resetConfirm: 'newPassword',
  change: 'newPassword',
};

export function classifyPasswordFailure(api: PasswordApi, error: unknown): PasswordOutcome {
  // 요청을 만들기 전에 잡힌 호출 오류는 보내지 않은 것이다.
  if (error instanceof ApiRequestError) return { type: 'notSent' };
  if (!isApiError(error)) return { type: 'unknown' };
  const { failure, beforeSend } = error;
  if (failure.kind === 'session-renewed') return api === 'change' ? { type: 'sessionRenewed' } : { type: 'rejected' };

  const form = classifyFormFailure(failure);
  switch (form.kind) {
    case 'silent':
      return { type: 'silent' };
    case 'csrf-retry':
      return { type: 'csrfRetry' };
    case 'csrf-unavailable':
      return { type: 'csrfUnavailable' };
    case 'transport':
      // network·timeout·예상 밖 2xx. 보내기 전에 끝난 것이 확인될 때만 반영 안 됨이다(FE-D061 (4)의 beforeSend).
      return beforeSend && failure.kind !== 'invalid-response' ? { type: 'notSent' } : { type: 'unknown' };
    case 'too-many':
      return {
        type: 'tooMany',
        ...(form.retryAfterSeconds === undefined ? {} : { retryAfterSeconds: form.retryAfterSeconds }),
        ...(failure.kind === 'http' && failure.problem?.code !== undefined ? { code: failure.problem.code } : {}),
      };
    case 'unavailable': {
      const code = failure.kind === 'http' ? failure.problem?.code : undefined;
      return code !== undefined && RETRYABLE_503[api].includes(code) ? { type: 'retryLater' } : { type: 'unknown' };
    }
    case 'rejected':
      return classifyRejected(api, form.status, form.code, failure.kind === 'http' ? failure.problem?.fieldErrors ?? [] : []);
  }
}

function classifyRejected(
  api: PasswordApi,
  status: number,
  code: string | undefined,
  fieldErrors: readonly { field: string; message: string }[],
): PasswordOutcome {
  // 500(COMMON_INTERNAL_ERROR 포함)과 그 밖의 5xx는 커밋 결과를 확인하지 못한 것으로 본다(MB-D035).
  if (status >= 500) return { type: 'unknown' };
  if (api === 'change') {
    if (status === 403 && code === MEMBER_ACCOUNT_DISABLED) return { type: 'accountDisabled' };
    if (status === 409) return { type: 'conflict' };
    if (status === 400 && code === 'MEMBER_CURRENT_PASSWORD_MISMATCH') return { type: 'currentMismatch' };
    if (status === 400 && code === 'MEMBER_PASSWORD_CHANGE_NOT_ALLOWED') return { type: 'changeNotAllowed' };
  }
  if (api === 'resetConfirm' && status === 400 && code === 'MEMBER_PASSWORD_RESET_TOKEN_INVALID') return { type: 'tokenInvalid' };
  if (api !== 'resetRequest' && status === 400 && code === 'MEMBER_PASSWORD_BREACHED') return { type: 'breached' };
  if (status === 400) {
    const field = fieldErrors.find((e) => e.field === FIELD[api]);
    if (field !== undefined) return { type: 'fieldError', field: FIELD[api], message: field.message };
  }
  return { type: 'rejected' };
}
