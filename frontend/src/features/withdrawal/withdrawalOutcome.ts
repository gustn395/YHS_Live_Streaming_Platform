import { isApiError } from '../../shared/api/apiError';
import { isSessionStoreUnavailable } from '../../shared/api/authErrorCodes';
import { classifyFormFailure } from '../../shared/api/formFailure';
import { ApiRequestError } from '../../shared/api/requestOptions';
import { MEMBER_EXPECTED_MEMBER_MISMATCH } from '../auth/logoutAllOutcome';
import { MEMBER_ACCOUNT_DISABLED } from '../profile/memberProfileApi';
import type { WITHDRAWAL_TEXT } from './withdrawalText';

type MessageKey = {
  [K in keyof typeof WITHDRAWAL_TEXT]: (typeof WITHDRAWAL_TEXT)[K] extends string ? K : never;
}[keyof typeof WITHDRAWAL_TEXT];

/**
 * 탈퇴 OTP 발급 상태에 미치는 영향(FE-D083 (2)).
 * - keep: 서버가 OTP를 검증하기 전에 끝났다(전송 전 실패, 401·403 CSRF·400 형식·429 등).
 * - clearInput: 값만 틀렸다(OTP는 그대로 유효).
 * - discard: OTP가 소비됐거나 무효일 수 있다. 다시 받아야 한다.
 */
export type OtpEffect = 'keep' | 'clearInput' | 'discard';

/**
 * 공통 결과(FE-D082).
 * - silent: 취소. 401 뒤 인증이 끝났으면 공통 Client가 취소로 끝내고 안내는 Provider가 한다.
 * - mismatch: 409 예상 memberId 불일치. 재인증 필요로 전환한다(FE-D082 (3)).
 * - disabled: 403 계정 사용 중지. 세션 종료로 처리한다(FE-D069 (1)).
 * - notice: 반영되지 않은 것이 확정된 실패. 인증을 유지하고 안내한다.
 */
type Common =
  | { kind: 'silent' }
  | { kind: 'mismatch' }
  | { kind: 'disabled' }
  | { kind: 'notice'; message: MessageKey; retryAfterSeconds?: number; field?: 'password' | 'otp' };

export type WithdrawFailure = (Common | { kind: 'unknown' }) & { otp: OtpEffect };
export type IssueFailure = Common | { kind: 'issueUnknown' };

type Classified = Common | { kind: 'unknown' };

/** 두 요청이 같이 쓰는 앞부분. 계약 코드별 해석은 각 함수가 한다(rejected는 null로 넘긴다). */
function classifyCommon(error: unknown, retryMessage: MessageKey): Classified | { kind: 'rejected'; status: number; code?: string } {
  // 요청을 만들기 전에 잡힌 호출 오류는 보내지 않은 것이다.
  if (error instanceof ApiRequestError) return { kind: 'notice', message: retryMessage };
  if (!isApiError(error)) return { kind: 'unknown' };
  const { failure, beforeSend } = error;
  if (failure.kind === 'session-renewed') return { kind: 'notice', message: retryMessage };
  const form = classifyFormFailure(failure);
  if (form.kind === 'silent') return { kind: 'silent' };
  if (form.kind === 'csrf-unavailable') return { kind: 'notice', message: 'csrfUnavailable' };
  // 보내기 전에 끝난 실패는 상태 코드와 관계없이 반영 안 됨이다(FE-D061 (4)의 beforeSend).
  if (beforeSend) return { kind: 'notice', message: retryMessage };
  switch (form.kind) {
    case 'csrf-retry':
      return { kind: 'notice', message: retryMessage };
    case 'too-many':
      return form.retryAfterSeconds === undefined
        ? { kind: 'notice', message: 'tooMany' }
        : { kind: 'notice', message: 'tooMany', retryAfterSeconds: form.retryAfterSeconds };
    case 'transport':
      return { kind: 'unknown' };
    case 'unavailable':
      return isSessionStoreUnavailable(failure) ? { kind: 'notice', message: 'unavailable' } : { kind: 'rejected', status: 503, ...codeOf(failure) };
    case 'rejected':
      if (form.status === 409 && form.code === MEMBER_EXPECTED_MEMBER_MISMATCH) return { kind: 'mismatch' };
      if (form.status === 403 && form.code === MEMBER_ACCOUNT_DISABLED) return { kind: 'disabled' };
      return form.code === undefined ? { kind: 'rejected', status: form.status } : { kind: 'rejected', status: form.status, code: form.code };
  }
}

function codeOf(failure: { kind: string; problem?: { code?: string } | null }): { code?: string } {
  const code = failure.kind === 'http' ? failure.problem?.code : undefined;
  return code === undefined ? {} : { code };
}

/** 탈퇴 요청 응답의 rejected(4xx·5xx·계약 밖 503)를 계약 코드로 해석한다(FE-D082 (4)·(5), FE-D083 (2)). */
function withdrawRejected(status: number, code: string | undefined): WithdrawFailure {
  if (status >= 500) return { kind: 'unknown', otp: 'discard' };
  switch (code) {
    case 'MEMBER_CURRENT_PASSWORD_MISMATCH':
      return { kind: 'notice', message: 'passwordMismatch', field: 'password', otp: 'keep' };
    case 'MEMBER_WITHDRAWAL_METHOD_MISMATCH':
      return { kind: 'notice', message: 'methodMismatch', otp: 'keep' };
    case 'MEMBER_WITHDRAWAL_OTP_MISMATCH':
      return { kind: 'notice', message: 'otpMismatch', field: 'otp', otp: 'clearInput' };
    case 'MEMBER_WITHDRAWAL_OTP_INVALID':
      return { kind: 'notice', message: 'otpInvalid', otp: 'discard' };
    case 'MEMBER_LAST_ADMIN_PROTECTED':
      return { kind: 'notice', message: 'lastAdmin', otp: 'discard' };
  }
  // 그 밖의 409(잠금 충돌·비밀번호 변경 충돌)는 OTP를 검증한 뒤일 수 있다.
  if (status === 409) return { kind: 'notice', message: 'conflict', otp: 'discard' };
  // 401(인증 유지)·403 그 밖·400 형식·계약 밖 4xx는 OTP 검증 전이다.
  return { kind: 'notice', message: 'retry', otp: 'keep' };
}

/**
 * 탈퇴 요청 실패의 의미와 OTP 발급 상태 처리(FE-D082·FE-D083). 결과 불명(전송 뒤 network·timeout, 500, 그 밖의 503·5xx,
 * 204가 아닌 2xx)은 인증을 유지하고 안내만 한다. 자동 재요청·자동 확인·알림을 만들지 않는다.
 */
export function classifyWithdrawFailure(error: unknown): WithdrawFailure {
  const result = classifyCommon(error, 'retry');
  switch (result.kind) {
    case 'rejected':
      return withdrawRejected(result.status, result.code);
    case 'unknown':
    case 'mismatch':
    case 'disabled':
      return { ...result, otp: 'discard' };
    case 'silent':
      return { kind: 'silent', otp: 'keep' };
    case 'notice':
      // 503 세션 저장소: 반영 안 됨이지만 OTP 검증(Redis) 단계에서 났을 수 있어 발급 상태를 버린다(FE-D083 (2)).
      return { ...result, otp: result.message === 'unavailable' ? 'discard' : 'keep' };
  }
}

/** 탈퇴 OTP 발급 실패의 의미(FE-D083 (1)). 결과 불명은 탈퇴 결과 불명과 다른 안내다(④ 보완 1). */
export function classifyIssueFailure(error: unknown): IssueFailure {
  const result = classifyCommon(error, 'issueRetry');
  switch (result.kind) {
    case 'unknown':
      return { kind: 'issueUnknown' };
    case 'rejected':
      if (result.status === 503 && result.code === 'MEMBER_OTP_DELIVERY_UNAVAILABLE') return { kind: 'notice', message: 'deliveryUnavailable' };
      if (result.status >= 500) return { kind: 'issueUnknown' };
      if (result.code === 'MEMBER_WITHDRAWAL_METHOD_MISMATCH') return { kind: 'notice', message: 'methodMismatch' };
      return { kind: 'notice', message: 'issueRetry' };
    default:
      return result;
  }
}
