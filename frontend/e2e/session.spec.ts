import { expect, test } from '@playwright/test';
import { ACCESS_COOKIE, authLockState, cookieNames, countAuthRequests, logInToApp, REFRESH_COOKIE } from './support/session';

/**
 * 인증 생명주기 E2E(FE-D054, test-spec E2E-04~08). 실제 Backend로 복원·Refresh·로그아웃·탭 간 조정을 확인한다.
 * 단언 실패 출력에 쿠키 값이 찍히지 않게 쿠키는 이름만 비교한다(fe06-e2e-ci.md Q10).
 */

test('E2E-04 로그인 뒤 새로고침하면 인증이 복원된다(Refresh 없음)', async ({ page }) => {
  await logInToApp(page);
  // 로그인 뒤 앱 레이아웃의 회원 프로필 조회(FE-D056)가 끝난 뒤(Header 닉네임 표시) 세기 시작한다. 제목만 보고 세면 늦게 나간
  // 조회가 새로고침과 겹쳐 함께 세진다(FE-13 S4, E2E-05·07과 같은 경합)
  await expect(page.getByRole('banner').locator('[title]')).toBeVisible();
  const counts = countAuthRequests(page);
  await page.reload();
  await expect(page.getByRole('heading', { name: '내 화면' })).toBeVisible();
  await expect(page).toHaveURL(/\/app$/);
  // 인증 복원 `/me` 1회 뒤 앱 레이아웃의 회원 프로필 조회 `/me`가 1회 더 나간다(FE-D056). Header 닉네임이 보일 때까지 기다린 뒤 센다
  await expect(page.getByRole('banner').locator('[title]')).toBeVisible();
  expect(counts).toEqual({ me: 2, refresh: 0 });
});

test('E2E-05 Access 쿠키를 지우고 새로고침하면 Refresh로 복원된다', async ({ page, context }) => {
  await logInToApp(page);
  // 앱 레이아웃의 회원 프로필 조회(FE-D056)가 끝난 뒤(Header 닉네임 표시) 쿠키를 지운다. 제목만 보고 지우면 늦게 나간 조회가
  // 401을 받아 새로고침 전에 Refresh를 시작할 수 있다(FE-08 S4, E2E-07과 같은 경쟁 조건)
  await expect(page.getByRole('banner').locator('[title]')).toBeVisible();
  // 실제 15분 만료가 아니라, 같은 401 AUTH_UNAUTHENTICATED 응답으로 FE 복구 경로를 확인한다(FE-D054 (1))
  await context.clearCookies({ name: ACCESS_COOKIE });
  const counts = countAuthRequests(page);
  await page.reload();
  await expect(page.getByRole('heading', { name: '내 화면' })).toBeVisible();
  await expect(page).toHaveURL(/\/app$/);
  // `/me` 401 → Refresh → `/me` 200(인증 복원) 뒤 회원 프로필 조회 `/me` 1회(FE-D056)
  await expect(page.getByRole('banner').locator('[title]')).toBeVisible();
  expect(counts).toEqual({ me: 3, refresh: 1 });
  expect(await cookieNames(page)).toContain(ACCESS_COOKIE);
});

test('E2E-06 로그아웃하면 보호 화면에 다시 들어갈 수 없다', async ({ page }) => {
  await logInToApp(page);
  await page.getByRole('button', { name: '로그아웃' }).click();
  await expect(page).toHaveURL(/\/login/);
  await expect(page.getByRole('status')).toHaveText('로그아웃했습니다.');
  const names = await cookieNames(page);
  expect(names).not.toContain(ACCESS_COOKIE);
  expect(names).not.toContain(REFRESH_COOKIE);
  await page.goto('/app');
  await expect(page).toHaveURL(/\/login\?from=%2Fapp$/);
});

test('E2E-07 같은 브라우저의 두 탭이 동시에 복원해도 Refresh는 한 번만 나간다', async ({ page: pageA, context }) => {
  await logInToApp(pageA);
  const pageB = await context.newPage();
  await pageB.goto('/app');
  await expect(pageB.getByRole('heading', { name: '내 화면' })).toBeVisible();
  // 두 Page 모두 앱 레이아웃의 회원 프로필 조회(FE-D056)가 끝난 뒤(Header 닉네임 표시) 쿠키를 지운다. 제목만 보고 지우면
  // Page B의 늦은 조회가 401을 받아 B가 먼저 Refresh를 시작해, 붙잡은 Refresh가 A의 것이 아니게 된다(원인·재현 기록은 regression-log FE-08 Phase 5)
  await expect(pageA.getByRole('banner').locator('[title]')).toBeVisible();
  await expect(pageB.getByRole('banner').locator('[title]')).toBeVisible();
  await context.clearCookies({ name: ACCESS_COOKIE });

  // Page A의 Refresh를 붙잡아 공통 잠금을 쥔 상태로 둔다. 실패·Timeout 때도 finally에서 놓아준다.
  let refreshRequests = 0;
  let release: () => void = () => undefined;
  const gate = new Promise<void>((resolve) => (release = resolve));
  await context.route('**/api/v1/auth/refresh', async (route) => {
    refreshRequests += 1;
    await gate;
    await route.continue();
  });
  try {
    const reloadA = pageA.reload();
    await expect.poll(() => refreshRequests).toBe(1);
    const reloadB = pageB.reload();
    // Page B는 같은 잠금을 기다린다(임의 대기 없이 Web Locks 상태로 확인)
    await expect.poll(() => authLockState(pageA)).toEqual({ held: 1, pending: 1 });
    release();
    await Promise.all([reloadA, reloadB]);
    await expect(pageA.getByRole('heading', { name: '내 화면' })).toBeVisible();
    await expect(pageB.getByRole('heading', { name: '내 화면' })).toBeVisible();
    expect(refreshRequests).toBe(1);
  } finally {
    release();
    await context.unrouteAll({ behavior: 'ignoreErrors' });
  }
});

test('E2E-08 한 탭에서 로그아웃하면 다른 탭도 새로고침 없이 로그인 화면으로 간다', async ({ page: pageA, context }) => {
  await logInToApp(pageA);
  const pageB = await context.newPage();
  await pageB.goto('/app');
  await expect(pageB.getByRole('heading', { name: '내 화면' })).toBeVisible();
  await pageA.getByRole('button', { name: '로그아웃' }).click();
  await expect(pageA).toHaveURL(/\/login/);
  await expect(pageB).toHaveURL(/\/login\?from=%2Fapp$/);
  await expect(pageB.getByRole('status')).toHaveText('로그아웃했습니다.');
});

// @slow: CI의 PR 실행에서는 빼고 main push·수동 실행에서 돈다(FE-D078). 다른 기기 세션 폐기는 FE E2E로 확인하지 않고
// Backend MB-T096(`LogoutAllApiIntegrationTest`)이 근거다. 문구는 test-spec FE-T073·FE-T074가 원본이다.
test('E2E-14 내 정보에서 모든 기기 로그아웃하면 로그인 화면으로 가고 보호 화면에 다시 들어갈 수 없다 @slow', async ({ page }) => {
  await logInToApp(page);
  await page.getByRole('banner').getByRole('link', { name: '내 정보', exact: true }).click();
  await expect(page).toHaveURL(/\/app\/me$/);
  const main = page.getByRole('main');
  await main.getByRole('button', { name: '모든 기기에서 로그아웃' }).click();
  await expect(main.getByText('이 기기를 포함한 모든 기기에서 로그아웃됩니다.')).toBeVisible();
  await expect(main.getByRole('button', { name: '취소' })).toBeFocused();
  // 로그인한 회원 ID(같은 BrowserContext의 쿠키로 `/me`를 조회). 본문의 expectedMemberId와 비교한다(FE-D080 (1))
  const me = (await (await page.request.get('/api/v1/members/me')).json()) as { memberId: number };

  const request = page.waitForRequest((r) => r.method() === 'POST' && r.url().endsWith('/api/v1/members/me/sessions/revoke-all'));
  const response = page.waitForResponse((r) => r.url().endsWith('/api/v1/members/me/sessions/revoke-all'));
  await main.getByRole('button', { name: '모두 로그아웃' }).click();
  const sent = await request;
  // CSRF 헤더는 값이 아니라 있는지만 본다(단언 실패 출력에 토큰 값이 찍히지 않게, fe06-e2e-ci.md Q10)
  expect(sent.headers()['x-xsrf-token'] !== undefined).toBe(true);
  // FE-13: 본문에 화면이 확인한 회원 ID를 싣는다. BE-14(#59) Merge 전 main Backend는 본문을 읽지 않고 204를 준다(MB-D048 ⑤)
  expect(sent.postDataJSON()).toEqual({ expectedMemberId: me.memberId });
  expect((await response).status()).toBe(204);

  // 인증이 끝나면 RequireAuth가 보호 화면을 `/login?from=`으로 보낸다(기존 로그아웃과 같음, E2E-11)
  await expect(page).toHaveURL(/\/login(\?|$)/);
  await expect(page.getByRole('status')).toHaveText('모든 기기에서 로그아웃했습니다.');
  const names = await cookieNames(page);
  expect(names).not.toContain(ACCESS_COOKIE);
  expect(names).not.toContain(REFRESH_COOKIE);
  await page.goto('/app');
  await expect(page).toHaveURL(/\/login\?from=%2Fapp$/);
});
