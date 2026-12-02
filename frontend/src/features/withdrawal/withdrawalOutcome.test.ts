import { describe, expect, it } from 'vitest';
import { ApiError, type ApiFailure } from '../../shared/api/apiError';
import { ApiRequestError } from '../../shared/api/requestOptions';
import { classifyIssueFailure, classifyWithdrawFailure } from './withdrawalOutcome';

// FE-T076·FE-T077: 탈퇴·탈퇴 OTP 발급 실패의 의미(FE-D082·FE-D083).
const http = (status: number, code?: string, retryAfterSeconds?: number): ApiFailure => ({
  kind: 'http',
  status,
  problem: code === undefined ? null : { code, fieldErrors: [] },
  ...(retryAfterSeconds === undefined ? {} : { retryAfterSeconds }),
});
const err = (failure: ApiFailure, beforeSend = false) => new ApiError(failure, { beforeSend });

describe('classifyWithdrawFailure: 결과와 OTP 발급 상태', () => {
  it.each<[string, unknown, object]>([
    ['취소', err({ kind: 'canceled' }), { kind: 'silent', otp: 'keep' }],
    ['전송 전 취소', err({ kind: 'canceled' }, true), { kind: 'silent', otp: 'keep' }],
    ['409 예상 memberId 불일치', err(http(409, 'MEMBER_EXPECTED_MEMBER_MISMATCH')), { kind: 'mismatch', otp: 'discard' }],
    ['403 계정 사용 중지', err(http(403, 'MEMBER_ACCOUNT_DISABLED')), { kind: 'disabled', otp: 'discard' }],
    // 반영 안 됨이 확정된 실패: 서버가 OTP를 검증하기 전이라 발급 상태를 유지한다
    ['401 뒤 Refresh 성공', err({ kind: 'session-renewed' }), { kind: 'notice', message: 'retry', otp: 'keep' }],
    ['401 뒤 인증 유지', err(http(401, 'AUTH_UNAUTHENTICATED')), { kind: 'notice', message: 'retry', otp: 'keep' }],
    ['403 CSRF', err(http(403, 'AUTH_CSRF_INVALID')), { kind: 'notice', message: 'retry', otp: 'keep' }],
    ['CSRF 쿠키 확보 실패', err({ kind: 'csrf-unavailable' }, true), { kind: 'notice', message: 'csrfUnavailable', otp: 'keep' }],
    ['전송 전 network', err({ kind: 'network' }, true), { kind: 'notice', message: 'retry', otp: 'keep' }],
    ['전송 전 500(CSRF 발급 실패)', err(http(500, 'COMMON_INTERNAL_ERROR'), true), { kind: 'notice', message: 'retry', otp: 'keep' }],
    ['요청을 만들기 전 오류', new ApiRequestError('x'), { kind: 'notice', message: 'retry', otp: 'keep' }],
    ['400 입력 형식', err(http(400, 'COMMON_INVALID_INPUT')), { kind: 'notice', message: 'retry', otp: 'keep' }],
    ['400 본문 형식', err(http(400, 'COMMON_BAD_REQUEST')), { kind: 'notice', message: 'retry', otp: 'keep' }],
    ['400 계정 유형과 확인 방식 불일치', err(http(400, 'MEMBER_WITHDRAWAL_METHOD_MISMATCH')), { kind: 'notice', message: 'methodMismatch', otp: 'keep' }],
    ['400 현재 비밀번호 불일치', err(http(400, 'MEMBER_CURRENT_PASSWORD_MISMATCH')), { kind: 'notice', message: 'passwordMismatch', field: 'password', otp: 'keep' }],
    ['429 비밀번호 확인 차단(Retry-After)', err(http(429, 'MEMBER_PASSWORD_CHANGE_TEMPORARILY_BLOCKED', 601)), { kind: 'notice', message: 'tooMany', retryAfterSeconds: 601, otp: 'keep' }],
    ['429 OTP 한도', err(http(429, 'AUTH_OTP_RATE_LIMITED', 120)), { kind: 'notice', message: 'tooMany', retryAfterSeconds: 120, otp: 'keep' }],
    ['429 Retry-After 없음', err(http(429)), { kind: 'notice', message: 'tooMany', otp: 'keep' }],
    ['계약 밖 4xx', err(http(404)), { kind: 'notice', message: 'retry', otp: 'keep' }],
    // OTP 값 불일치는 입력만 비운다
    ['400 OTP 불일치', err(http(400, 'MEMBER_WITHDRAWAL_OTP_MISMATCH')), { kind: 'notice', message: 'otpMismatch', field: 'otp', otp: 'clearInput' }],
    // OTP가 소비됐거나 무효일 수 있는 실패는 발급 상태를 버린다
    ['400 OTP 무효', err(http(400, 'MEMBER_WITHDRAWAL_OTP_INVALID')), { kind: 'notice', message: 'otpInvalid', otp: 'discard' }],
    ['409 마지막 ADMIN', err(http(409, 'MEMBER_LAST_ADMIN_PROTECTED')), { kind: 'notice', message: 'lastAdmin', otp: 'discard' }],
    ['409 잠금 충돌', err(http(409, 'MEMBER_ADMIN_CHANGE_CONFLICT')), { kind: 'notice', message: 'conflict', otp: 'discard' }],
    ['409 비밀번호 변경 충돌', err(http(409, 'MEMBER_PASSWORD_CHANGE_CONFLICT')), { kind: 'notice', message: 'conflict', otp: 'discard' }],
    ['코드 없는 409', err(http(409)), { kind: 'notice', message: 'conflict', otp: 'discard' }],
    ['503 세션 저장소', err(http(503, 'AUTH_SESSION_STORE_UNAVAILABLE')), { kind: 'notice', message: 'unavailable', otp: 'discard' }],
    // 결과 불명
    ['전송 뒤 network', err({ kind: 'network' }), { kind: 'unknown', otp: 'discard' }],
    ['전송 뒤 timeout', err({ kind: 'timeout' }), { kind: 'unknown', otp: 'discard' }],
    ['204가 아닌 2xx', err({ kind: 'invalid-response', status: 200 }), { kind: 'unknown', otp: 'discard' }],
    ['500 커밋 결과 미확인', err(http(500, 'COMMON_INTERNAL_ERROR')), { kind: 'unknown', otp: 'discard' }],
    ['코드 없는 503', err(http(503)), { kind: 'unknown', otp: 'discard' }],
    ['502', err(http(502)), { kind: 'unknown', otp: 'discard' }],
    ['ApiError가 아닌 예외', new Error('x'), { kind: 'unknown', otp: 'discard' }],
  ])('%s', (_name, error, expected) => {
    expect(classifyWithdrawFailure(error)).toEqual(expected);
  });
});

describe('classifyIssueFailure: 탈퇴 OTP 발급 실패', () => {
  it.each<[string, unknown, object]>([
    ['취소', err({ kind: 'canceled' }), { kind: 'silent' }],
    ['409 예상 memberId 불일치', err(http(409, 'MEMBER_EXPECTED_MEMBER_MISMATCH')), { kind: 'mismatch' }],
    ['403 계정 사용 중지', err(http(403, 'MEMBER_ACCOUNT_DISABLED')), { kind: 'disabled' }],
    ['401 뒤 Refresh 성공', err({ kind: 'session-renewed' }), { kind: 'notice', message: 'issueRetry' }],
    ['403 CSRF', err(http(403, 'AUTH_CSRF_INVALID')), { kind: 'notice', message: 'issueRetry' }],
    ['CSRF 쿠키 확보 실패', err({ kind: 'csrf-unavailable' }, true), { kind: 'notice', message: 'csrfUnavailable' }],
    ['전송 전 timeout', err({ kind: 'timeout' }, true), { kind: 'notice', message: 'issueRetry' }],
    ['400 계정 유형 불일치', err(http(400, 'MEMBER_WITHDRAWAL_METHOD_MISMATCH')), { kind: 'notice', message: 'methodMismatch' }],
    ['429 발급 제한', err(http(429, 'AUTH_OTP_RATE_LIMITED', 45)), { kind: 'notice', message: 'tooMany', retryAfterSeconds: 45 }],
    ['503 메일 발송 실패', err(http(503, 'MEMBER_OTP_DELIVERY_UNAVAILABLE')), { kind: 'notice', message: 'deliveryUnavailable' }],
    ['503 세션 저장소', err(http(503, 'AUTH_SESSION_STORE_UNAVAILABLE')), { kind: 'notice', message: 'unavailable' }],
    ['계약 밖 4xx', err(http(400, 'COMMON_INVALID_INPUT')), { kind: 'notice', message: 'issueRetry' }],
    // 발급 결과 불명: 탈퇴 결과 불명과 다른 안내(④ 보완 1)
    ['전송 뒤 network', err({ kind: 'network' }), { kind: 'issueUnknown' }],
    ['202가 아닌 2xx·형식 오류', err({ kind: 'invalid-response', status: 202 }), { kind: 'issueUnknown' }],
    ['500', err(http(500)), { kind: 'issueUnknown' }],
    ['코드 없는 503', err(http(503)), { kind: 'issueUnknown' }],
  ])('%s', (_name, error, expected) => {
    expect(classifyIssueFailure(error)).toEqual(expected);
  });
});
