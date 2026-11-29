import { describe, expect, it } from 'vitest';
import { ApiError, type ApiFailure } from '../../shared/api/apiError';
import { ApiRequestError } from '../../shared/api/requestOptions';
import { classifyPasswordFailure, type PasswordApi } from './passwordOutcome';

// FE-T064·FE-T065·FE-T066의 분류 부분: API별로 "반영 안 됨 확정"과 "결과 불명"을 나눈다(FE-D064·FE-D066·FE-D068).
// 토큰·입력값을 어떻게 할지는 화면이 정한다. FE-D048(Refresh 결과 불명)과 섞지 않는다.

const http = (status: number, code?: string, fieldErrors: { field: string; message: string }[] = [], retryAfterSeconds?: number): ApiFailure => ({
  kind: 'http',
  status,
  problem: code === undefined && fieldErrors.length === 0 ? null : { ...(code === undefined ? {} : { code }), fieldErrors },
  ...(retryAfterSeconds === undefined ? {} : { retryAfterSeconds }),
});
const err = (failure: ApiFailure, beforeSend = false) => new ApiError(failure, { beforeSend });
const classify = (api: PasswordApi, failure: ApiFailure, beforeSend = false) => classifyPasswordFailure(api, err(failure, beforeSend));

const ALL: PasswordApi[] = ['resetRequest', 'resetConfirm', 'change'];

describe('세 API 공통', () => {
  it.each(ALL)('%s: 취소는 표시하지 않는다', (api) => {
    expect(classify(api, { kind: 'canceled' })).toEqual({ type: 'silent' });
    expect(classify(api, { kind: 'canceled' }, true)).toEqual({ type: 'silent' });
  });

  it.each(ALL)('%s: network·timeout은 전송 전이 확인되면 반영 안 됨, 아니면 결과 불명', (api) => {
    expect(classify(api, { kind: 'network' }, true)).toEqual({ type: 'notSent' });
    expect(classify(api, { kind: 'timeout' }, true)).toEqual({ type: 'notSent' });
    expect(classify(api, { kind: 'network' })).toEqual({ type: 'unknown' });
    expect(classify(api, { kind: 'timeout' })).toEqual({ type: 'unknown' });
  });

  it.each(ALL)('%s: 예상 밖 2xx(형식 오류)·500·그 밖 5xx는 결과 불명', (api) => {
    expect(classify(api, { kind: 'invalid-response', status: 200 })).toEqual({ type: 'unknown' });
    expect(classify(api, http(500, 'COMMON_INTERNAL_ERROR'))).toEqual({ type: 'unknown' });
    expect(classify(api, http(500))).toEqual({ type: 'unknown' });
    expect(classify(api, http(502))).toEqual({ type: 'unknown' });
  });

  it.each(ALL)('%s: CSRF 403·CSRF 저장 실패·429는 반영 안 됨', (api) => {
    expect(classify(api, http(403, 'AUTH_CSRF_INVALID'))).toEqual({ type: 'csrfRetry' });
    expect(classify(api, { kind: 'csrf-unavailable' }, true)).toEqual({ type: 'csrfUnavailable' });
    expect(classify(api, http(429, 'COMMON_TOO_MANY_REQUESTS', [], 120))).toEqual({ type: 'tooMany', retryAfterSeconds: 120, code: 'COMMON_TOO_MANY_REQUESTS' });
    expect(classify(api, http(429))).toEqual({ type: 'tooMany' });
  });

  it.each(ALL)('%s: ApiError가 아닌 전송 전 오류(ApiRequestError)는 반영 안 됨, 알 수 없는 예외는 결과 불명', (api) => {
    expect(classifyPasswordFailure(api, new ApiRequestError('x'))).toEqual({ type: 'notSent' });
    expect(classifyPasswordFailure(api, new Error('x'))).toEqual({ type: 'unknown' });
  });
});

describe('재설정 요청', () => {
  it('503 COMMON_RATE_LIMIT_UNAVAILABLE만 반영 안 됨(재시도), 다른 503은 결과 불명', () => {
    expect(classify('resetRequest', http(503, 'COMMON_RATE_LIMIT_UNAVAILABLE'))).toEqual({ type: 'retryLater' });
    expect(classify('resetRequest', http(503, 'AUTH_SESSION_STORE_UNAVAILABLE'))).toEqual({ type: 'unknown' });
    expect(classify('resetRequest', http(503))).toEqual({ type: 'unknown' });
  });

  it('400은 email 필드 오류 또는 입력 거부(반영 안 됨)', () => {
    expect(classify('resetRequest', http(400, 'COMMON_INVALID_INPUT', [{ field: 'email', message: '이메일 형식' }]))).toEqual({ type: 'fieldError', field: 'email', message: '이메일 형식' });
    expect(classify('resetRequest', http(400, 'COMMON_INVALID_INPUT'))).toEqual({ type: 'rejected' });
  });
});

describe('재설정 확정', () => {
  it.each(['AUTH_SESSION_STORE_UNAVAILABLE', 'COMMON_RATE_LIMIT_UNAVAILABLE', 'MEMBER_PASSWORD_CHECK_UNAVAILABLE'])('503 %s는 반영 안 됨(재시도)', (code) => {
    expect(classify('resetConfirm', http(503, code))).toEqual({ type: 'retryLater' });
  });

  it('명시되지 않은 503은 결과 불명', () => {
    expect(classify('resetConfirm', http(503, 'OTHER'))).toEqual({ type: 'unknown' });
  });

  it('토큰 무효·유출·새 비밀번호 필드 오류를 구분한다', () => {
    expect(classify('resetConfirm', http(400, 'MEMBER_PASSWORD_RESET_TOKEN_INVALID'))).toEqual({ type: 'tokenInvalid' });
    expect(classify('resetConfirm', http(400, 'MEMBER_PASSWORD_BREACHED'))).toEqual({ type: 'breached' });
    expect(classify('resetConfirm', http(400, 'COMMON_INVALID_INPUT', [{ field: 'newPassword', message: '10자 이상' }]))).toEqual({ type: 'fieldError', field: 'newPassword', message: '10자 이상' });
    expect(classify('resetConfirm', http(400, 'COMMON_INVALID_INPUT', [{ field: 'token', message: 'x' }]))).toEqual({ type: 'rejected' });
  });

  it('변경 전용 코드는 재설정에서 의미가 없다(반영 안 됨으로만 본다)', () => {
    expect(classify('resetConfirm', http(400, 'MEMBER_CURRENT_PASSWORD_MISMATCH'))).toEqual({ type: 'rejected' });
    expect(classify('resetConfirm', http(403, 'MEMBER_ACCOUNT_DISABLED'))).toEqual({ type: 'rejected' });
  });
});

describe('비밀번호 변경', () => {
  it.each(['AUTH_SESSION_STORE_UNAVAILABLE', 'MEMBER_PASSWORD_CHECK_UNAVAILABLE'])('503 %s는 반영 안 됨(재시도)', (code) => {
    expect(classify('change', http(503, code))).toEqual({ type: 'retryLater' });
  });

  it('COMMON_RATE_LIMIT_UNAVAILABLE 등 명시되지 않은 503은 결과 불명', () => {
    expect(classify('change', http(503, 'COMMON_RATE_LIMIT_UNAVAILABLE'))).toEqual({ type: 'unknown' });
  });

  it('session-renewed·403 DISABLED·409·400 각 코드', () => {
    expect(classify('change', { kind: 'session-renewed' })).toEqual({ type: 'sessionRenewed' });
    expect(classify('change', http(403, 'MEMBER_ACCOUNT_DISABLED'))).toEqual({ type: 'accountDisabled' });
    expect(classify('change', http(409, 'MEMBER_PASSWORD_CHANGE_CONFLICT'))).toEqual({ type: 'conflict' });
    expect(classify('change', http(400, 'MEMBER_CURRENT_PASSWORD_MISMATCH'))).toEqual({ type: 'currentMismatch' });
    expect(classify('change', http(400, 'MEMBER_PASSWORD_CHANGE_NOT_ALLOWED'))).toEqual({ type: 'changeNotAllowed' });
    expect(classify('change', http(400, 'MEMBER_PASSWORD_BREACHED'))).toEqual({ type: 'breached' });
    expect(classify('change', http(400, 'COMMON_INVALID_INPUT', [{ field: 'newPassword', message: 'm' }]))).toEqual({ type: 'fieldError', field: 'newPassword', message: 'm' });
  });

  it('401(인증 복구 실패)과 그 밖의 4xx는 반영 안 됨', () => {
    expect(classify('change', http(401, 'AUTH_UNAUTHENTICATED'))).toEqual({ type: 'rejected' });
    expect(classify('change', http(404))).toEqual({ type: 'rejected' });
  });

  it('토큰 무효 코드는 변경에서 의미가 없다', () => {
    expect(classify('change', http(400, 'MEMBER_PASSWORD_RESET_TOKEN_INVALID'))).toEqual({ type: 'rejected' });
  });
});
