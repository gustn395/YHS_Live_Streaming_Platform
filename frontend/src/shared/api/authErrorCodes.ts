import type { ApiFailure } from './apiError';

/** Backend 인증 오류 코드(docs/global/module.md 2장, G-D003·G-D007)와 인증 회원 확인 코드. Backend에 없는 코드는 만들지 않는다. */
export const AUTH_UNAUTHENTICATED = 'AUTH_UNAUTHENTICATED';
export const AUTH_SESSION_STORE_UNAVAILABLE = 'AUTH_SESSION_STORE_UNAVAILABLE';
/** CSRF 토큰 누락·불일치(G-D014). 권한 문제가 아니다(FE-D021). */
export const AUTH_CSRF_INVALID = 'AUTH_CSRF_INVALID';
/** 화면이 보여 준 회원과 요청을 인증한 회원이 다르다(member MB-D048. 댓글 작성은 comment CM-D024). 서버는 아무것도 바꾸지 않았다. */
export const MEMBER_EXPECTED_MEMBER_MISMATCH = 'MEMBER_EXPECTED_MEMBER_MISMATCH';
/** 정지·탈퇴 등으로 쓸 수 없는 회원의 403(member). 로그인·OTP·Refresh·프로필·비밀번호·탈퇴 화면이 함께 판정한다. */
export const MEMBER_ACCOUNT_DISABLED = 'MEMBER_ACCOUNT_DISABLED';
/** 레이트 리밋 저장소 장애 503(global CommonErrorCode). 인증 실패가 아니다. */
export const COMMON_RATE_LIMIT_UNAVAILABLE = 'COMMON_RATE_LIMIT_UNAVAILABLE';

/** 403 AUTH_CSRF_INVALID인지. */
export function isCsrfInvalid(failure: ApiFailure): boolean {
  return failure.kind === 'http' && failure.status === 403 && failure.problem?.code === AUTH_CSRF_INVALID;
}

/** ProblemDetail 401 AUTH_UNAUTHENTICATED인지. */
export function isUnauthenticated(failure: ApiFailure): boolean {
  return failure.kind === 'http' && failure.status === 401 && failure.problem?.code === AUTH_UNAUTHENTICATED;
}

/** 503 AUTH_SESSION_STORE_UNAVAILABLE(세션 저장소 장애)인지. 인증 실패가 아니다. */
export function isSessionStoreUnavailable(failure: ApiFailure): boolean {
  return failure.kind === 'http' && failure.status === 503 && failure.problem?.code === AUTH_SESSION_STORE_UNAVAILABLE;
}
