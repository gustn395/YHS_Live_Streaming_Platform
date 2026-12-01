import { describe, expect, it } from 'vitest';
import { ApiError, type ApiFailure } from '../../shared/api/apiError';
import { ApiRequestError } from '../../shared/api/requestOptions';
import { classifyLogoutAllFailure } from './logoutAllOutcome';

// FE-T074: 모든 기기 로그아웃 실패의 의미(FE-D076). retry는 반영되지 않은 것이 확정된 실패, unknown은 처리 결과 불명,
// silent는 표시하지 않음(취소). 401 뒤 인증이 끝났으면 공통 Client가 취소로 끝내고 Provider가 FE-D047~FE-D049대로
// 상태를 바꾼다. 인증이 유지됐으면(Refresh 일시 장애·결과 불명) 401 실패가 그대로 와서 다시 시도 안내다.
const http = (status: number, code?: string): ApiFailure => ({
  kind: 'http',
  status,
  problem: code === undefined ? null : { code, fieldErrors: [] },
});
const err = (failure: ApiFailure, beforeSend = false) => new ApiError(failure, { beforeSend });

describe('classifyLogoutAllFailure', () => {
  it.each<[string, unknown, string]>([
    ['취소(세대 변경 포함)', err({ kind: 'canceled' }), 'silent'],
    ['401 뒤 Refresh 성공(session-renewed)', err({ kind: 'session-renewed' }), 'retry'],
    ['401 뒤 인증 유지(Refresh 일시 장애·결과 불명)', err(http(401, 'AUTH_UNAUTHENTICATED')), 'retry'],
    ['403 CSRF', err(http(403, 'AUTH_CSRF_INVALID')), 'retry'],
    ['CSRF 쿠키 확보 실패', err({ kind: 'csrf-unavailable' }, true), 'retry'],
    ['503 세션 저장소', err(http(503, 'AUTH_SESSION_STORE_UNAVAILABLE')), 'retry'],
    ['전송 전 network', err({ kind: 'network' }, true), 'retry'],
    ['전송 전 timeout(잠금 대기 초과 등)', err({ kind: 'timeout' }, true), 'retry'],
    ['요청을 만들기 전 오류', new ApiRequestError('x'), 'retry'],
    ['계약 밖 4xx', err(http(400, 'COMMON_INVALID_INPUT')), 'retry'],
    ['429', err({ kind: 'http', status: 429, problem: null }), 'retry'],
    ['전송 뒤 network', err({ kind: 'network' }), 'unknown'],
    ['전송 뒤 timeout(잠금 보유 상한 포함)', err({ kind: 'timeout' }), 'unknown'],
    ['예상 밖 2xx', err({ kind: 'invalid-response', status: 200 }), 'unknown'],
    ['코드 없는 503', err(http(503)), 'unknown'],
    ['500', err(http(500, 'COMMON_INTERNAL_ERROR')), 'unknown'],
    ['ApiError가 아닌 예외', new Error('x'), 'unknown'],
    // CodeRabbit CR-1: CSRF 토큰 발급(`GET /csrf`)이 HTTP 오류로 끝나면 공통 Client가 그 실패를 beforeSend로 던진다.
    // revoke-all은 보내지 않았으므로 상태 코드와 관계없이 반영 안 됨(retry)이다. 취소는 그대로 silent다.
    ['전송 전 500(CSRF 발급 실패)', err(http(500, 'COMMON_INTERNAL_ERROR'), true), 'retry'],
    ['전송 전 코드 없는 503', err(http(503), true), 'retry'],
    ['전송 전 401', err(http(401, 'AUTH_UNAUTHENTICATED'), true), 'retry'],
    ['전송 전 취소', err({ kind: 'canceled' }, true), 'silent'],
    ['전송 전 invalid-response', err({ kind: 'invalid-response', status: 200 }, true), 'retry'],
    // FE-13(FE-D080 (2), MB-D048): 서버가 확정한 회원 불일치. 다른 409와 전송 전 실패는 기존 분류다.
    ['409 MEMBER_EXPECTED_MEMBER_MISMATCH', err(http(409, 'MEMBER_EXPECTED_MEMBER_MISMATCH')), 'mismatch'],
    ['코드가 다른 409', err(http(409, 'MEMBER_ADMIN_CHANGE_CONFLICT')), 'retry'],
    ['코드 없는 409', err(http(409)), 'retry'],
    ['400 COMMON_INVALID_INPUT(본문 누락·형식 오류)', err(http(400, 'COMMON_INVALID_INPUT')), 'retry'],
  ])('%s → %s', (_name, error, expected) => {
    expect(classifyLogoutAllFailure(error)).toBe(expected);
  });
});
