import { randomBytes } from 'node:crypto';
import { expect, test, type Page } from '@playwright/test';
import { messageIds, waitForNewResetLink } from './support/mailpit';
import { logIn, logInToApp } from './support/session';

// FE-08 비밀번호 재설정·변경(FE-D063~FE-D070, test-spec E2E-10·11). 화면 문구는 src/features/password/passwordText.ts와 같다
// (ESLint가 e2e → src import를 막는다). @slow: CI의 PR 실행에서는 빼고 main push·수동 실행에서 돈다(FE-D070).
// 재설정 링크(일회용 토큰)와 비밀번호는 일회용 테스트 값이며 출력하지 않는다. 주소 검사는 참·거짓만 비교해 실패 메시지에도 남기지 않는다.

/** 새 비밀번호: 24자 Base64url(가입 규칙 10~30자 안, 아이디·서비스 이름 파생어 아님). */
const newPassword = () => randomBytes(18).toString('base64url');

/** 회원 단위 OTP 발급 간격(MB-D017: 새 로그인에도 60초). 같은 회원으로 다시 로그인하기 전에 이만큼 기다린다. */
const OTP_ISSUE_INTERVAL_MS = 61_000;

async function fillNewPassword(page: Page, value: string) {
  await page.getByLabel('새 비밀번호', { exact: true }).fill(value);
  await page.getByLabel('새 비밀번호 확인', { exact: true }).fill(value);
}

/**
 * 첫 로그인의 OTP 발급 뒤 60초가 지나기 전에 같은 회원이 다시 로그인하면 서버가 429로 막는다(정상 동작).
 * firstLoginDone은 첫 로그인이 끝난 시각이라 실제 발급 시각보다 늦으므로, 이 시각부터 기다리면 간격이 지난다.
 */
async function waitOtpInterval(page: Page, firstLoginDone: number) {
  const remaining = firstLoginDone + OTP_ISSUE_INTERVAL_MS - Date.now();
  if (remaining > 0) await page.waitForTimeout(remaining);
}

test('E2E-10 메일 링크로 비밀번호를 재설정하면 주소에서 토큰이 지워지고 새 비밀번호로 로그인된다 @slow', async ({ page }) => {
  test.setTimeout(150_000);
  // 재설정 메일은 ACTIVE LOCAL 회원에게만 간다(MB-D034). 가입 직후는 PENDING이라 첫 로그인(OTP)으로 활성화한 뒤 로그아웃한다
  const account = await logInToApp(page);
  const firstLoginDone = Date.now();
  await page.getByRole('button', { name: '로그아웃' }).click();
  await expect(page).toHaveURL(/\/login(\?|$)/);
  await page.getByRole('link', { name: '비밀번호를 잊으셨나요?' }).click();
  await expect(page).toHaveURL(/\/password-reset\/request$/);

  await page.getByLabel('이메일').fill(account.email);
  const before = await messageIds(account.email);
  await page.getByRole('button', { name: '재설정 링크 받기' }).click();
  await expect(page.getByRole('status')).toContainText('가장 최근에 발급된 링크만 사용할 수 있습니다.');

  const link = await waitForNewResetLink(account.email, before);
  await page.goto(link);
  await expect(page.getByRole('heading', { name: '새 비밀번호 설정' })).toBeVisible();
  await expect.poll(() => new URL(page.url()).hash === '', { message: '주소에 fragment가 남았습니다' }).toBe(true);
  expect(new URL(page.url()).pathname).toBe('/password-reset');

  const password = newPassword();
  await fillNewPassword(page, password);
  await page.getByRole('button', { name: '비밀번호 재설정' }).click();
  await expect(page).toHaveURL(/\/login$/);
  await expect(page.getByRole('status')).toHaveText('비밀번호를 재설정했습니다. 새 비밀번호로 로그인하세요.');

  await waitOtpInterval(page, firstLoginDone);
  await logIn(page, { ...account, password });
});

test('E2E-11 내 정보에서 비밀번호를 바꾸면 이 브라우저의 로그인은 유지되고 새 비밀번호로 다시 로그인된다 @slow', async ({ page }) => {
  test.setTimeout(150_000);
  const account = await logInToApp(page);
  const firstLoginDone = Date.now();
  await page.getByRole('banner').getByRole('link', { name: '내 정보', exact: true }).click();
  await page.getByRole('main').getByRole('link', { name: '비밀번호 변경' }).click();
  await expect(page).toHaveURL(/\/app\/me\/password$/);

  const password = newPassword();
  await page.getByLabel('현재 비밀번호', { exact: true }).fill(account.password);
  await fillNewPassword(page, password);
  await page.getByRole('button', { name: '비밀번호 변경' }).click();

  await expect(page).toHaveURL(/\/app\/me$/);
  await expect(page.getByText('비밀번호를 변경했습니다. 다른 기기에서는 다시 로그인해야 합니다.')).toBeVisible();
  // 이 브라우저의 인증은 유지된다(MB-D033): 새로고침해도 보호 화면에 머문다
  await page.reload();
  await expect(page.getByRole('heading', { name: '내 정보' })).toBeVisible();
  await expect(page).toHaveURL(/\/app\/me$/);

  // 내 정보 화면에는 `모든 기기에서 로그아웃`도 있어(FE-D075) 이름 부분 일치를 피하고 Header 로그아웃만 누른다
  await page.getByRole('banner').getByRole('button', { name: '로그아웃', exact: true }).click();
  await expect(page).toHaveURL(/\/login(\?|$)/);
  await waitOtpInterval(page, firstLoginDone);
  await logIn(page, { ...account, password });
});
