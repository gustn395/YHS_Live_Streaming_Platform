import { randomBytes } from 'node:crypto';
import { expect, test, type BrowserContext, type Page } from '@playwright/test';
import { readE2eEnv, type E2eEnv } from './support/env';
import { messageIds, waitForNewOtp } from './support/mailpit';
import { ACCESS_COOKIE } from './support/session';

/**
 * Google 로그인 E2E(FE-D071, test-spec E2E-12·13): Backend는 Google 엔드포인트 설정만 가짜 OIDC 공급자
 * (`support/oidcStub.ts`)로 바꾸고 실제 OIDC 코드 경로(state·nonce·PKCE·ID Token 서명·클레임 검증)를 그대로 지난다.
 * `@google` 테스트는 비밀번호 가입을 하지 않으므로 HIBP 스텁 최소 호출 수에서 빠진다(e2e_report `hibp_min_ok`).
 *
 * 실제 Google 차단(FE-D071 (5)): 브라우저의 Google 호스트 요청은 가로채 중단하고 기록이 0건인지 단언한다.
 * Backend의 서버 간 token·JWKS 요청은 Backend 기동 전 설정 검사(oidc_env_check.py)가 막는다. 그리고 E2E-12가 성공했다는
 * 것 자체가 token·JWKS를 스텁에서 받았다는 증거다: 스텁이 발급한 code는 실제 Google token 엔드포인트에서 통과할 수 없고,
 * 스텁 키로 서명한 ID Token은 실제 Google JWKS로 검증되지 않는다.
 *
 * 앱 소스를 import하지 않고 화면에 보이는 이름으로만 조작한다. 단언 실패 출력에 OTP·state·code가 찍히지 않게 쓴다.
 */

const CALLBACK_PATH = '/api/v1/auth/oauth2/code/google';

function isRealGoogleHost(hostname: string): boolean {
  return hostname === 'accounts.google.com' || hostname === 'googleapis.com' || hostname.endsWith('.googleapis.com');
}

/** context의 실제 Google 요청을 중단하고 호스트 이름만 기록한다. */
async function blockRealGoogle(context: BrowserContext): Promise<string[]> {
  const blocked: string[] = [];
  await context.route(
    (url) => isRealGoogleHost(url.hostname),
    async (route) => {
      blocked.push(new URL(route.request().url()).hostname);
      await route.abort('blockedbyclient');
    },
  );
  return blocked;
}

function newGoogleEmail(): string {
  return `g_${randomBytes(6).toString('hex')}@e2e.test`;
}

/** 로그인 화면에서 Google 로그인을 시작해 가짜 OIDC 공급자 화면에 도착한다. */
async function startGoogleLogin(page: Page, env: E2eEnv): Promise<void> {
  await page.goto(`${env.baseUrl}/login`);
  await page.getByRole('link', { name: 'Google로 로그인' }).click();
  await expect(page.getByRole('heading', { name: 'OIDC 테스트 공급자' })).toBeVisible();
  // 주소에는 state·nonce가 있으므로 출처만 비교한다
  expect(new URL(page.url()).origin, 'Google 로그인 이동 대상 출처').toBe(new URL(env.oidcStubUrl).origin);
}

async function fillStubForm(page: Page, email: string, verified: boolean): Promise<void> {
  await page.getByLabel('이메일', { exact: true }).fill(email);
  await page.getByLabel('이메일 확인됨').setChecked(verified);
}

/** 콜백(Backend)의 302 이동 대상 경로·쿼리. 화면은 표시 뒤 주소에서 error를 지우므로 응답에서 확인한다(FE-D038). */
function callbackRedirect(page: Page, baseUrl: string): Promise<string> {
  return page
    .waitForResponse((r) => new URL(r.url()).pathname === CALLBACK_PATH)
    .then((r) => {
      const target = new URL(r.headers().location ?? '', baseUrl);
      return r.status() === 302 ? `${target.pathname}${target.search}` : `응답 ${r.status()}`;
    });
}

test('E2E-12 새 Google 회원이 가짜 OIDC 공급자에서 허용하면 OTP를 거쳐 /app에 도착한다 @google', async ({ page, context }) => {
  const env = readE2eEnv();
  const blocked = await blockRealGoogle(context);
  const email = newGoogleEmail();

  await startGoogleLogin(page, env);
  await fillStubForm(page, email, true);
  const before = await messageIds(email);
  const redirect = callbackRedirect(page, env.baseUrl);
  await page.getByRole('button', { name: '허용' }).click();
  expect(await redirect, '콜백 이동 대상').toBe('/login/otp');

  await expect(page.getByRole('heading', { name: '인증 번호 확인' })).toBeVisible();
  const otp = await waitForNewOtp(email, before);
  await page.getByLabel('인증 번호').fill(otp);
  await page.getByRole('button', { name: '확인', exact: true }).click();
  await expect(page).toHaveURL(/\/app$/);
  await expect(page.getByRole('heading', { name: '내 화면' })).toBeVisible();
  expect(blocked, '실제 Google 요청').toEqual([]);
});

test('E2E-13 Google 로그인을 거절하거나 이메일이 확인되지 않으면 로그인 화면에 안내한다 @google', async ({ browser }) => {
  const env = readE2eEnv();
  const { baseUrl } = env;
  // 두 실패 흐름은 서로 다른 테스트 사용자, 독립 BrowserContext(쿠키·스토리지·인증 상태), 새 OAuth 시작으로 격리한다
  const flows = [
    {
      name: '거절',
      button: '거절',
      verified: true,
      redirect: '/login?error=oauth_failed',
      text: 'Google 로그인에 실패했습니다. 다시 시도해 주세요.',
    },
    {
      name: '이메일 미확인',
      button: '허용',
      verified: false,
      redirect: '/login?error=oauth_email_unverified',
      text: 'Google 계정의 이메일이 확인되지 않았습니다. Google에서 이메일을 확인한 뒤 다시 시도해 주세요.',
    },
  ] as const;

  for (const flow of flows) {
    const context = await browser.newContext();
    try {
      const blocked = await blockRealGoogle(context);
      const page = await context.newPage();
      await startGoogleLogin(page, env);
      await fillStubForm(page, newGoogleEmail(), flow.verified);
      const redirect = callbackRedirect(page, baseUrl);
      await page.getByRole('button', { name: flow.button }).click();
      expect(await redirect, `${flow.name}: 콜백 이동 대상`).toBe(flow.redirect);

      await expect(page.getByRole('heading', { name: '로그인' })).toBeVisible();
      await expect(page.getByText(flow.text, { exact: true })).toBeVisible();
      // 표시한 뒤 주소에서 error를 지운다(FE-D038)
      await expect(page).toHaveURL(`${baseUrl}/login`);
      expect((await context.cookies()).map((c) => c.name).filter((n) => n === ACCESS_COOKIE), `${flow.name}: 인증 쿠키`).toEqual([]);
      expect(blocked, `${flow.name}: 실제 Google 요청`).toEqual([]);
    } finally {
      await context.close();
    }
  }
});
