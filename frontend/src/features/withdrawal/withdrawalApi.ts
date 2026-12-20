import { withSignal } from '../../shared/api/requestOptions';
import type { ApiClient } from '../../shared/api/apiClient';
import type { ApiSchema } from '../../shared/api/contract';
import { parseIsoInstant } from '../../shared/time/isoInstant';

/** 본인 확인 수단(FE-D081 (1)): LOCAL은 현재 비밀번호, GOOGLE은 탈퇴 OTP(앞자리 0을 유지하는 문자열). */
export type WithdrawalProof = { password: string } | { otp: string };

export interface WithdrawalOtpIssued {
  /** 만료 시각(epoch ms). */
  otpExpiresAt: number;
}

function parseNoContent(_data: unknown, status: number): void {
  if (status !== 204) throw new Error('회원 탈퇴 응답 상태 오류');
}

function parseIssued(data: unknown, status: number): WithdrawalOtpIssued {
  if (status !== 202 || typeof data !== 'object' || data === null) throw new Error('탈퇴 OTP 응답 형식 오류');
  return { otpExpiresAt: parseIsoInstant((data as Record<string, unknown>).otpExpiresAt, 'otpExpiresAt') };
}

/**
 * 탈퇴 OTP 발급(`POST /api/v1/members/me/withdrawal/otp`, member MB-D046·MB-D048). 202만 성공이다.
 * 인증이 필요하고 Backend가 계정 상태에 따라 인증 쿠키를 지울 수 있어 session 범위·인증 쿠키 공통 잠금 안에서 보낸다
 * (FE-D082 (1), FE-D061). 401 복구는 공통 Client가 하고 이 요청은 다시 보내지 않는다(FE-D082 (2)).
 */
export function issueWithdrawalOtp(client: ApiClient, expectedMemberId: number, signal?: AbortSignal): Promise<WithdrawalOtpIssued> {
  return client.request(
    {
      method: 'post',
      path: '/v1/members/me/withdrawal/otp',
      authScope: 'session',
      authCookieLock: true,
      // 화면이 확인한 회원 ID. 서버는 인증 주체와 일치하는지만 검증한다(MB-D048).
      data: { expectedMemberId } satisfies ApiSchema<'ExpectedMemberRequest'>,
      ...withSignal(signal),
    },
    parseIssued,
  );
}

/**
 * 회원 탈퇴(`POST /api/v1/members/me/withdrawal`, member MB-D045·MB-D048). 204만 성공이고 Backend가 인증 쿠키를 지운다.
 * session 범위·인증 쿠키 공통 잠금 안에서 보내고, 자동으로 다시 보내지 않는다(FE-D082 (1)·(2)).
 */
export function withdraw(client: ApiClient, proof: WithdrawalProof, expectedMemberId: number, signal?: AbortSignal): Promise<void> {
  return client.request(
    {
      method: 'post',
      path: '/v1/members/me/withdrawal',
      authScope: 'session',
      authCookieLock: true,
      data: { ...proof, expectedMemberId } satisfies ApiSchema<'WithdrawalRequest'>,
      ...withSignal(signal),
    },
    parseNoContent,
  );
}
