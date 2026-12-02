import { http, HttpResponse } from 'msw';
import { describe, expect, it } from 'vitest';
import { server } from '../../test/msw/server';
import { createFakeAuthBridge } from '../../test/fakeAuthBridge';
import { createApiClient } from '../../shared/api/apiClient';
import { ApiError, type ApiFailure } from '../../shared/api/apiError';
import { issueWithdrawalOtp, withdraw } from './withdrawalApi';

// FE-T077(요청 계약): 세 요청은 session 범위·인증 쿠키 잠금 안이고 본문에 expectedMemberId를 싣는다(FE-D082 (1), MB-D048).
const WITHDRAWAL = '*/api/v1/members/me/withdrawal';
const WITHDRAWAL_OTP = '*/api/v1/members/me/withdrawal/otp';

function clientWithBridge() {
  const client = createApiClient();
  const fake = createFakeAuthBridge();
  client.attachAuthBridge(fake.bridge);
  return { client, stats: fake.stats };
}

async function failureOf(promise: Promise<unknown>): Promise<ApiFailure> {
  try {
    await promise;
  } catch (error) {
    if (error instanceof ApiError) return error.failure;
    throw error;
  }
  throw new Error('요청이 성공했다');
}

function capture(path: string, response: () => Response) {
  const seen: { csrf: string | null; body: unknown }[] = [];
  server.use(
    http.post(path, async ({ request }) => {
      seen.push({ csrf: request.headers.get('X-XSRF-TOKEN'), body: await request.json() });
      return response();
    }),
  );
  return seen;
}

describe('withdraw', () => {
  it('LOCAL: 현재 비밀번호와 expectedMemberId를 CSRF 헤더와 함께 인증 쿠키 잠금 안에서 보내고 204면 끝난다', async () => {
    document.cookie = 'XSRF-TOKEN=t1; path=/';
    const seen = capture(WITHDRAWAL, () => new HttpResponse(null, { status: 204 }));
    const { client, stats } = clientWithBridge();
    await expect(withdraw(client, { password: 'pass word 1234' }, 7)).resolves.toBeUndefined();
    expect(seen).toEqual([{ csrf: 't1', body: { password: 'pass word 1234', expectedMemberId: 7 } }]);
    expect(stats.lockRuns).toBe(1);
  });

  it('GOOGLE: OTP는 앞자리 0을 유지한 문자열로 보낸다', async () => {
    document.cookie = 'XSRF-TOKEN=t1; path=/';
    const seen = capture(WITHDRAWAL, () => new HttpResponse(null, { status: 204 }));
    const { client } = clientWithBridge();
    await withdraw(client, { otp: '0420' }, 9);
    expect(seen.map((s) => s.body)).toEqual([{ otp: '0420', expectedMemberId: 9 }]);
  });

  it('session 범위라 브리지 없이 보내지 않는다', async () => {
    await expect(withdraw(createApiClient(), { password: 'x' }, 7)).rejects.toThrow('AuthBridge');
  });

  it('204가 아닌 2xx는 invalid-response(성공으로 단정하지 않는다)', async () => {
    document.cookie = 'XSRF-TOKEN=t1; path=/';
    server.use(http.post(WITHDRAWAL, () => HttpResponse.json({}, { status: 200 })));
    const { client } = clientWithBridge();
    expect(await failureOf(withdraw(client, { password: 'x' }, 7))).toEqual({ kind: 'invalid-response', status: 200 });
  });
});

describe('issueWithdrawalOtp', () => {
  it('expectedMemberId만 담아 인증 쿠키 잠금 안에서 보내고 202의 otpExpiresAt을 epoch ms로 돌려준다', async () => {
    document.cookie = 'XSRF-TOKEN=t1; path=/';
    const seen = capture(WITHDRAWAL_OTP, () => HttpResponse.json({ otpExpiresAt: '2026-12-02T04:05:06.123456Z' }, { status: 202 }));
    const { client, stats } = clientWithBridge();
    await expect(issueWithdrawalOtp(client, 7)).resolves.toEqual({ otpExpiresAt: Date.UTC(2026, 11, 2, 4, 5, 6, 123) });
    expect(seen).toEqual([{ csrf: 't1', body: { expectedMemberId: 7 } }]);
    expect(stats.lockRuns).toBe(1);
  });

  it.each([
    ['202가 아닌 2xx', () => HttpResponse.json({ otpExpiresAt: '2026-12-02T04:05:06Z' }, { status: 200 }), 200],
    ['만료 시각 형식 오류', () => HttpResponse.json({ otpExpiresAt: '2026-12-02 04:05:06' }, { status: 202 }), 202],
    ['본문 없음', () => new HttpResponse(null, { status: 202 }), 202],
  ])('%s면 invalid-response', async (_name, response, status) => {
    document.cookie = 'XSRF-TOKEN=t1; path=/';
    server.use(http.post(WITHDRAWAL_OTP, response));
    const { client } = clientWithBridge();
    expect(await failureOf(issueWithdrawalOtp(client, 7))).toEqual({ kind: 'invalid-response', status });
  });
});
