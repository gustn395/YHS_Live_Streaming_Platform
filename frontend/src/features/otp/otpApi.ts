import { withSignal } from '../../shared/api/requestOptions';
import type { ApiClient } from '../../shared/api/apiClient';
import { parseIsoInstant } from '../../shared/time/isoInstant';
import { type AuthPrincipal, verifyOtpCode } from '../auth';

/** 재발송 최소 간격(MB-D015). 안내용이고 최종 판단은 서버 429다. */
export const RESEND_INTERVAL_SECONDS = 60;

/** Backend OtpRequiredResponse(MB-D015). 만료 시각은 epoch ms로 바꿔 둔다(타이머용). */
export interface OtpRequired {
  otpExpiresAt: number;
}

/**
 * 로그인 성공 전환의 주체(FE-D034). 모양은 memberId·role이다(FE-D050). Backend LoginSuccessResponse의
 * accessTokenExpiresAt은 형식만 검사하고 두지 않는다(FE-D043). 토큰은 HttpOnly 쿠키에만 있다.
 */
export type LoginPrincipal = AuthPrincipal;

/**
 * 200 `OtpRequiredResponse` 계약 검사(로그인·재발송 공통). 200이 아니거나 본문이 어긋나면 던져서 공통 Client가
 * invalid-response로 바꾼다(FE-D032 (3)와 같은 원칙).
 */
export function parseOtpRequired(data: unknown, status: number): OtpRequired {
  if (status !== 200) throw new Error('OTP 대기 응답 상태 오류');
  if (typeof data !== 'object' || data === null) throw new Error('OTP 대기 응답 형식 오류');
  const body = data as Record<string, unknown>;
  if (body.status !== 'OTP_REQUIRED') throw new Error('status 형식 오류');
  return { otpExpiresAt: parseIsoInstant(body.otpExpiresAt, 'otpExpiresAt') };
}

/**
 * OTP 확인(`POST /api/v1/auth/otp/verify`). Challenge는 HttpOnly 쿠키로 간다. code는 문자열 그대로 보내 앞자리 0을
 * 지킨다(FE-D035). 실패해도 다시 보내지 않는다(시도 횟수를 쓴다). 실제 어댑터가 있으면 화면은 공통 잠금 안의 확인
 * 함수(AuthContext.verifyOtp, FE-D046)를 쓰고, 이 함수는 잠금이 없을 때의 직접 경로다.
 */
export function verifyOtp(client: ApiClient, code: string, signal?: AbortSignal): Promise<LoginPrincipal> {
  return verifyOtpCode(client, code, signal);
}

/** OTP 재발송(`POST /api/v1/auth/otp/resend`). 본문 없음. 실패해도 다시 보내지 않는다. */
export function resendOtp(client: ApiClient, signal?: AbortSignal): Promise<OtpRequired> {
  return client.request(
    {
      method: 'post',
      path: '/v1/auth/otp/resend',
      authScope: 'none',
      ...withSignal(signal),
    },
    parseOtpRequired,
  );
}
