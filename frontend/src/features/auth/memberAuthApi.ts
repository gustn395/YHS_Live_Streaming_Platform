import { isPositiveId } from '../../shared/api/responseGuards';
import { withSignal } from '../../shared/api/requestOptions';
import type { ApiClient } from '../../shared/api/apiClient';
import type { ApiSchema } from '../../shared/api/contract';
import { parseIsoInstant } from '../../shared/time/isoInstant';

/** 인증 주체(FE-D050). 로그인 성공·Refresh·`/me` 응답에서 같은 모양으로 만든다. 토큰은 HttpOnly 쿠키에만 있다. */
export interface AuthPrincipal {
  memberId: number;
  role: string;
}

/** 인증 상태의 principal(타입은 어댑터가 정함, FE-D050)에서 memberId를 꺼낸다. 모양이 다르면 null. */
export function principalMemberId(principal: unknown): number | null {
  if (typeof principal !== 'object' || principal === null) return null;
  const { memberId } = principal as { memberId?: unknown };
  return typeof memberId === 'number' ? memberId : null;
}

function parsePrincipalFields(body: Record<string, unknown>): AuthPrincipal {
  const { memberId, role } = body;
  if (!isPositiveId(memberId)) throw new Error('memberId 형식 오류');
  if (typeof role !== 'string' || role === '') throw new Error('role 형식 오류');
  return { memberId, role };
}

function asObject(data: unknown, what: string): Record<string, unknown> {
  if (typeof data !== 'object' || data === null) throw new Error(`${what} 형식 오류`);
  return data as Record<string, unknown>;
}

/**
 * Backend LoginSuccessResponse(OTP 확인·Refresh 공통) 계약 검사. `accessTokenExpiresAt`은 Instant 형식만 받고(FE-D043)
 * principal에는 두지 않는다(FE-D050). 어긋나면 던져서 공통 Client가 invalid-response로 바꾼다.
 */
export function parseLoginSuccess(data: unknown, status: number): AuthPrincipal {
  if (status !== 200) throw new Error('로그인 완료 응답 상태 오류');
  const body = asObject(data, '로그인 완료 응답');
  const principal = parsePrincipalFields(body);
  parseIsoInstant(body.accessTokenExpiresAt, 'accessTokenExpiresAt');
  return principal;
}

/** Backend MemberProfileResponse에서 principal만 꺼낸다. 다른 회원 정보는 전역에 두지 않는다(FE-D050). */
function parseMemberProfile(data: unknown, status: number): AuthPrincipal {
  if (status !== 200) throw new Error('회원 정보 응답 상태 오류');
  return parsePrincipalFields(asObject(data, '회원 정보 응답'));
}

/**
 * 인증 확인용 현재 회원 조회(`GET /api/v1/members/me`, FE-D045). 인증 확인 절차 안에서만 부르며 범위는 initialization이라
 * 401이어도 자동 복구로 다시 들어가지 않는다(FE-D047).
 */
export function fetchMe(client: ApiClient, signal?: AbortSignal): Promise<AuthPrincipal> {
  return client.request(
    { method: 'get', path: '/v1/members/me', authScope: 'initialization', ...withSignal(signal) },
    parseMemberProfile,
  );
}

/** Refresh(`POST /api/v1/auth/refresh`, MB-D020). 공통 잠금 안에서만 부른다(FE-D046). 자동 재시도 없음. */
export function refreshSession(client: ApiClient, signal?: AbortSignal): Promise<AuthPrincipal> {
  return client.request(
    { method: 'post', path: '/v1/auth/refresh', authScope: 'none', ...withSignal(signal) },
    parseLoginSuccess,
  );
}

/**
 * OTP 확인(`POST /api/v1/auth/otp/verify`). 인증 쿠키를 바꾸므로 공통 잠금 안에서 보낸다(FE-D046). code는 문자열 그대로
 * 보내 앞자리 0을 지킨다(FE-D035). 실패해도 다시 보내지 않는다.
 */
export function verifyOtpCode(client: ApiClient, code: string, signal?: AbortSignal): Promise<AuthPrincipal> {
  return client.request(
    { method: 'post', path: '/v1/auth/otp/verify', authScope: 'none', data: { code } satisfies ApiSchema<'OtpVerifyRequest'>, ...withSignal(signal) },
    parseLoginSuccess,
  );
}

function parseNoContent(_data: unknown, status: number): void {
  if (status !== 204) throw new Error('로그아웃 응답 상태 오류');
}

/**
 * 모든 기기 로그아웃(`POST /api/v1/members/me/sessions/revoke-all`, MB-D039). 인증이 필요한 요청이라 session 범위이고,
 * 성공하면 Backend가 인증 쿠키를 지우므로 인증 쿠키 공통 잠금 안에서 보낸다(FE-D076 (1), FE-D061). 204만 성공이다.
 * 401 복구는 공통 Client가 하고 이 요청은 다시 보내지 않는다(FE-D047).
 */
export function revokeAllSessions(client: ApiClient, expectedMemberId: number, signal?: AbortSignal): Promise<void> {
  return client.request(
    {
      method: 'post',
      path: '/v1/members/me/sessions/revoke-all',
      authScope: 'session',
      authCookieLock: true,
      // 화면이 확인한 회원 ID. 서버는 인증 주체와 일치하는지만 검증한다(FE-D080 (1), member MB-D048, BE-14 #61).
      data: { expectedMemberId } satisfies ApiSchema<'ExpectedMemberRequest'>,
      ...withSignal(signal),
    },
    parseNoContent,
  );
}

/** 로그아웃(`POST /api/v1/auth/logout`, MB-D022). 204만 성공이다(FE-D052). 자동 Refresh·재시도 없음. */
export function logoutRequest(client: ApiClient, signal?: AbortSignal): Promise<void> {
  return client.request(
    { method: 'post', path: '/v1/auth/logout', authScope: 'none', ...withSignal(signal) },
    parseNoContent,
  );
}
