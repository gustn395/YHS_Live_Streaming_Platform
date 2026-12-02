import { expect, test } from '@playwright/test';
import { ACCESS_COOKIE, cookieNames, logInToApp, REFRESH_COOKIE } from './support/session';

// @slow: CI의 PR 실행에서는 빼고 main push·수동 실행에서 돈다(FE-D085). GOOGLE 탈퇴·예상 memberId 불일치 409·DB 익명화는
// FE E2E로 확인하지 않고 Backend MB-T119·MB-T121·MB-T123·MB-T130·MB-T131이 근거다. 문구는 test-spec FE-T075~FE-T077이 원본이다.
test('E2E-15 LOCAL 회원 탈퇴하면 로그인 화면에 완료 안내, 인증 쿠키 없음, 보호 화면 차단, 같은 계정 로그인 실패 @slow', async ({ page }) => {
  const account = await logInToApp(page);
  await page.getByRole('banner').getByRole('link', { name: '내 정보', exact: true }).click();
  await expect(page).toHaveURL(/\/app\/me$/);
  await page.getByRole('main').getByRole('link', { name: '회원 탈퇴', exact: true }).click();
  await expect(page).toHaveURL(/\/app\/me\/withdrawal$/);
  const main = page.getByRole('main');
  await expect(main.getByText('탈퇴하면 계정 정보가 즉시 익명화되고 되돌릴 수 없습니다.')).toBeVisible();
  // 로그인한 회원 ID(같은 BrowserContext의 쿠키로 `/me`를 조회). 본문의 expectedMemberId와 비교한다(FE-D082 (1))
  const me = (await (await page.request.get('/api/v1/members/me')).json()) as { memberId: number };

  await main.getByRole('checkbox', { name: '위 내용을 확인했으며 회원 탈퇴에 동의합니다.' }).check();
  await main.getByLabel('현재 비밀번호', { exact: true }).fill(account.password);
  const request = page.waitForRequest((r) => r.method() === 'POST' && r.url().endsWith('/api/v1/members/me/withdrawal'));
  const response = page.waitForResponse((r) => r.url().endsWith('/api/v1/members/me/withdrawal'));
  await main.getByRole('button', { name: '회원 탈퇴', exact: true }).click();
  const sent = await request;
  // CSRF 헤더는 값이 아니라 있는지만 본다. 본문은 비밀번호가 들어 있어 통째로 비교하지 않고(실패 출력에 값이 찍히지 않게,
  // fe06-e2e-ci.md Q10) 필드 이름과 expectedMemberId만 비교한다.
  expect(sent.headers()['x-xsrf-token'] !== undefined).toBe(true);
  const body = sent.postDataJSON() as Record<string, unknown>;
  expect(Object.keys(body).sort()).toEqual(['expectedMemberId', 'password']);
  expect(body.expectedMemberId === me.memberId).toBe(true);
  expect((await response).status()).toBe(204);

  // 탈퇴 성공 뒤 이동은 인증 가드 한 곳만 하고 되돌아갈 곳(from)을 붙이지 않는다(FE-D084)
  await expect(page).toHaveURL(/\/login$/);
  await expect(page.getByRole('status')).toHaveText('회원 탈퇴가 완료되었습니다.');
  const names = await cookieNames(page);
  expect(names).not.toContain(ACCESS_COOKIE);
  expect(names).not.toContain(REFRESH_COOKIE);
  await page.goto('/app');
  await expect(page).toHaveURL(/\/login\?from=%2Fapp$/);

  // 같은 아이디·비밀번호로 다시 로그인하면 실패한다(username은 익명화로 지워졌다, MB-D045 ③)
  await page.getByLabel('아이디').fill(account.username);
  await page.getByLabel('비밀번호', { exact: true }).fill(account.password);
  await page.getByRole('button', { name: '로그인', exact: true }).click();
  await expect(page.getByRole('alert')).toHaveText('아이디 또는 비밀번호가 올바르지 않습니다.');
  await expect(page).toHaveURL(/\/login\?from=%2Fapp$/);
  expect(await cookieNames(page)).not.toContain(ACCESS_COOKIE);
});
