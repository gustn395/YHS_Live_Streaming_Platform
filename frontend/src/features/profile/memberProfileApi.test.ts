import { http, HttpResponse } from 'msw';
import { beforeEach, describe, expect, it } from 'vitest';
import { server } from '../../test/msw/server';
import { createApiClient } from '../../shared/api/apiClient';
import { createFakeAuthBridge } from '../../test/fakeAuthBridge';
import { fetchProfile, parseProfileResponse, updateNickname } from './memberProfileApi';

// FE-T060(응답 계약): Backend MemberProfileResponse 8개 필드·열거값·계정 유형별 username(MB-D028, member module.md API 표).
// FE-T119 (1): 닉네임 수정 본문의 expectedMemberId(FE-D200).

const ME = '*/api/v1/members/me';
const local = (overrides: Record<string, unknown> = {}) => ({
  memberId: 7,
  accountType: 'LOCAL',
  username: 'tester01',
  email: 'tester@example.com',
  emailVerified: true,
  nickname: '테스터',
  role: 'USER',
  accountStatus: 'ACTIVE',
  ...overrides,
});
const google = (overrides: Record<string, unknown> = {}) => local({ accountType: 'GOOGLE', username: null, ...overrides });

describe('parseProfileResponse', () => {
  it('LOCAL·GOOGLE 정상 응답을 프로필로 돌려준다', () => {
    expect(parseProfileResponse(local(), 200, 7)).toEqual({ type: 'profile', profile: local() });
    expect(parseProfileResponse(google(), 200, 7)).toEqual({ type: 'profile', profile: google() });
  });

  it('memberId가 기대와 다르면 다른 필드가 틀려도 형식 오류가 아니라 불일치로 돌려준다(검사 순서)', () => {
    expect(parseProfileResponse(local({ memberId: 8 }), 200, 7)).toEqual({ type: 'memberMismatch' });
    expect(parseProfileResponse({ memberId: 8, nickname: 3 }, 200, 7)).toEqual({ type: 'memberMismatch' });
  });

  it.each([
    ['200이 아닌 성공 상태', local(), 204],
    ['본문이 객체가 아님', 'x', 200],
    ['memberId 누락', local({ memberId: undefined }), 200],
    ['memberId 0', local({ memberId: 0 }), 200],
    ['memberId 소수', local({ memberId: 7.5 }), 200],
    ['accountType 계약 밖 값', local({ accountType: 'KAKAO' }), 200],
    ['LOCAL인데 username null', local({ username: null }), 200],
    ['GOOGLE인데 username 있음', google({ username: 'g' }), 200],
    ['email 문자열 아님', local({ email: 1 }), 200],
    ['emailVerified 불리언 아님', local({ emailVerified: 'true' }), 200],
    ['nickname 문자열 아님', local({ nickname: null }), 200],
    ['role 빈 문자열', local({ role: '' }), 200],
    ['accountStatus 계약 밖 값', local({ accountStatus: 'LOCKED' }), 200],
  ])('%s이면 형식 오류로 던진다', (_name, body, status) => {
    expect(() => parseProfileResponse(body, status, 7)).toThrow();
  });

  it('LOCAL username은 문자열이면 받는다(계약은 GOOGLE null만 정한다, 빈 문자열 금지 같은 규칙을 더하지 않음)', () => {
    expect(parseProfileResponse(local({ username: '' }), 200, 7)).toMatchObject({ type: 'profile' });
  });

  it('role은 비어 있지 않은 문자열이면 받는다(Backend 역할 추가에 깨지지 않음)', () => {
    expect(parseProfileResponse(local({ role: 'ADMIN' }), 200, 7)).toMatchObject({ type: 'profile' });
  });
});

describe('fetchProfile·updateNickname', () => {
  beforeEach(() => {
    document.cookie = 'XSRF-TOKEN=t1; path=/';
  });

  it('조회는 session 범위 GET이다(브리지 없으면 보내지 않음, FE-D056 (2))', async () => {
    let calls = 0;
    server.use(
      http.get(ME, () => {
        calls += 1;
        return HttpResponse.json(local());
      }),
    );
    const client = createApiClient();
    // session 범위는 브리지 없이 보내지 않는다(FE-D010). 범위를 지정했다는 증거다.
    await expect(fetchProfile(client, { expectedMemberId: 7 })).rejects.toThrow(/AuthBridge/);
    expect(calls).toBe(0);
  });

  it('수정은 닉네임과 예상 memberId를 담은 PATCH를 CSRF 헤더와 함께 보낸다(FE-T119 (1))', async () => {
    let seen: { body: unknown; csrf: string | null } | null = null;
    server.use(
      http.patch(ME, async ({ request }) => {
        seen = { body: await request.json(), csrf: request.headers.get('X-XSRF-TOKEN') };
        return HttpResponse.json(local({ nickname: '새이름' }));
      }),
    );
    const client = createApiClient();
    const fake = createFakeAuthBridge();
    client.attachAuthBridge(fake.bridge);
    await expect(updateNickname(client, { nickname: '새이름', expectedMemberId: 7 })).resolves.toEqual({
      type: 'profile',
      profile: local({ nickname: '새이름' }),
    });
    expect(seen).toEqual({ body: { nickname: '새이름', expectedMemberId: 7 }, csrf: 't1' });
    expect(fake.stats.lockRuns).toBe(1); // 인증 쿠키 잠금 안에서 보낸다(FE-D061)
  });

  it('조회도 인증 쿠키 잠금 안에서 보낸다(FE-D061)', async () => {
    server.use(http.get(ME, () => HttpResponse.json(local())));
    const client = createApiClient();
    const fake = createFakeAuthBridge();
    client.attachAuthBridge(fake.bridge);
    await expect(fetchProfile(client, { expectedMemberId: 7 })).resolves.toMatchObject({ type: 'profile' });
    expect(fake.stats.lockRuns).toBe(1);
  });

  it('잠금 메서드가 없는 브리지로는 조회·수정을 보내지 않는다', async () => {
    let calls = 0;
    server.use(
      http.get(ME, () => {
        calls += 1;
        return HttpResponse.json(local());
      }),
    );
    const client = createApiClient();
    client.attachAuthBridge({ currentEpoch: () => 1, sessionSignal: () => new AbortController().signal, recoverSession: async () => 'unavailable' });
    await expect(fetchProfile(client, { expectedMemberId: 7 })).rejects.toThrow(/runWithAuthLock/);
    await expect(updateNickname(client, { nickname: 'x', expectedMemberId: 7 })).rejects.toThrow(/runWithAuthLock/);
    expect(calls).toBe(0);
  });
});
